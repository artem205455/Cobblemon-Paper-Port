/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Generic behaviour brain for the original Cobblemon behaviour JSON files.
 * It resolves the original configurations with the full MoLang runtime,
 * executes configuration scripts, `onAdd`/`onRemove`/`undo` scripts, keeps
 * expiring memories, tracks the active activity and dispatches the original
 * task names to registered or built-in handlers.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.visual.MoNumber
import com.cobblemon.paper.engine.visual.MoObject
import com.cobblemon.paper.engine.visual.MoString
import com.cobblemon.paper.engine.visual.MoValue
import com.cobblemon.paper.engine.visual.Molang
import com.cobblemon.paper.engine.visual.MolangScope
import java.util.Locale
import java.util.Random

/** One stored memory value and its optional expiration tick. */
data class BrainMemoryEntry(val value: MoValue, val expiresAtTick: Long? = null)

/** Result of one brain tick: the dispatched task (if any) and active activity. */
data class BrainTickOutcome(
    val task: BehaviourTask?,
    val priority: Int?,
    val activity: String,
    val switchedActivity: Boolean = false,
)

/**
 * Server-side generic brain running original behaviour definitions.
 *
 * Hosts (Paper Pokémon, NPCs, ...) provide the `q.entity` query object (its
 * `config`, `behaviour`, `world`, `data` and native methods) and can register
 * a [taskHandler] for tasks that require world/game access. Built-in handlers
 * cover original `activity_change`, `run_script`/`script` and `memory_aspect`
 * tasks, and the memory query functions used by original MoLang scripts.
 */
class BehaviourBrain(
    val registry: BehaviourRegistry,
    val entity: MoObject,
    val query: MoObject = MoObject().apply { method("entity") { _, _ -> entity } },
    val entityType: String = "cobblemon:pokemon",
    val behaviourIds: List<String> = emptyList(),
    val random: Random? = null,
    val maxDepth: Int = 32,
    val includeAuto: Boolean = true,
) {
    val scope: MolangScope = MolangScope(query = query, random = random)

    private val memoryEntries = linkedMapOf<String, BrainMemoryEntry>()
    private val appliedBehaviours = linkedSetOf<String>()
    private val tasksByActivity = linkedMapOf<String, MutableList<PrioritizedBehaviourTask>>()
    private val taskStarts = linkedMapOf<String, Long>()
    private val wanderControl = MoObject()

    private var resolved: ResolvedBehaviour = ResolvedBehaviour()
    private var initialized = false
    private var nowTick = 0L

    /** The active original activity (for example `idle`, `fight` or `core`). */
    var currentActivity: String = "idle"
        private set

    var lastTask: BehaviourTask? = null
        private set

    /** Task names seen in original task graphs that no built-in or host handler processed. */
    val unknownTasks: MutableSet<String> = linkedSetOf()

    /** Scripts that failed to parse or execute; kept for diagnostics instead of crashing the entity. */
    val scriptErrors: MutableList<String> = mutableListOf()

    /** Optional host task handler. Return null when the task is not handled by the host. */
    var taskHandler: ((BehaviourTask, BehaviourBrain, Long) -> Boolean?)? = null

    /** Called by the built-in `memory_aspect` task to add or remove an aspect. */
    var aspectSetter: ((String, Boolean) -> Unit)? = null

    val resolvedBehaviour: ResolvedBehaviour get() = resolved
    val applied: Set<String> get() = appliedBehaviours
    val memories: Map<String, BrainMemoryEntry> get() = memoryEntries
    val currentTasksByActivity: Map<String, List<PrioritizedBehaviourTask>>
        get() = tasksByActivity.mapValues { (_, list) -> list.toList() }
    val isInitialized: Boolean get() = initialized

    init {
        wanderControl
            .method("set_center") { args, _ ->
                wanderControl.members["center_x"] = MoNumber(args.getOrNull(0)?.asNumber() ?: 0.0)
                wanderControl.members["center_y"] = MoNumber(args.getOrNull(1)?.asNumber() ?: 0.0)
                wanderControl.members["center_z"] = MoNumber(args.getOrNull(2)?.asNumber() ?: 0.0)
                if (args.size >= 4) wanderControl.members["vertical_range"] = MoNumber(args[3].asNumber())
                if (args.size >= 5) wanderControl.members["horizontal_range"] = MoNumber(args[4].asNumber())
                MoNumber(1.0)
            }
            .method("set_path_cooldown_ticks") { args, _ ->
                wanderControl.members["path_cooldown_ticks"] = MoNumber(args.getOrNull(0)?.asNumber() ?: 0.0)
                MoNumber(1.0)
            }
            .method("reset") { _, _ ->
                wanderControl.members.clear()
                MoNumber(1.0)
            }
        installMemoryFunctions()
    }

    /** Original brain initialization: resolves auto and explicit behaviours. */
    fun initialize() {
        if (initialized) return
        val ids = resolvedIds(behaviourIds)
        applyResolved(registry.resolve(ids, scope, maxDepth, filterTaskConditions = false))
        initialized = true
    }

    /** Re-resolves behaviours (for example after a form or ownership change). */
    fun reapply(newBehaviourIds: List<String> = behaviourIds) {
        val ids = resolvedIds(newBehaviourIds)
        applyResolved(registry.resolve(ids, scope, maxDepth, filterTaskConditions = false))
        initialized = true
    }

    private fun resolvedIds(explicit: List<String>): List<String> {
        if (!includeAuto) return explicit.distinct()
        val auto = registry.autoBehaviours(entityType).map { it.id.path }
        return (auto + explicit).distinct()
    }

    private fun applyResolved(next: ResolvedBehaviour) {
        val previousApplied = appliedBehaviours.toSet()
        val removed = previousApplied - next.appliedBehaviours
        for (id in removed) {
            val definition = registry[id] ?: continue
            runRemovalScripts(definition)
        }
        appliedBehaviours.clear()
        appliedBehaviours.addAll(next.appliedBehaviours)
        resolved = next
        applyConfigVariables(next.variables)

        for (script in next.earlyScripts) {
            runScriptSafe(script)
        }
        tasksByActivity.clear()
        for ((activity, tasks) in next.tasksByActivity) {
            tasksByActivity[activity] = tasks.toMutableList()
        }
        for (script in next.lateScripts) {
            runScriptSafe(script)
        }
        for (id in next.appliedBehaviours) {
            if (id in previousApplied) continue
            val definition = registry[id] ?: continue
            for (script in definition.onAdd) {
                runScriptSafe(script)
            }
        }
        if (currentActivity !in tasksByActivity && currentActivity != "core") {
            currentActivity = "idle"
        }
    }

    private fun runRemovalScripts(definition: BehaviourDefinition) {
        val scripts = (definition.onRemove + definition.undo).distinct()
        for (script in scripts) {
            runScriptSafe(script)
        }
    }

    private fun runScriptSafe(script: String): MoValue? = try {
        MolangScripts.execute(script, scope)
    } catch (e: RuntimeException) {
        scriptErrors.add("${script.take(120)}: ${e.message}")
        null
    }

    private fun applyConfigVariables(variables: Map<String, Double>) {
        if (variables.isEmpty()) return
        val config = entity.members["config"] as? MoObject
            ?: MoObject().also { entity.members["config"] = it }
        variables.forEach { (name, value) ->
            config.members.putIfAbsent(name, MoNumber(value))
        }
    }

    /** Runs one brain tick: expires memories, selects the highest-priority task and dispatches it. */
    fun tick(tick: Long): BrainTickOutcome {
        nowTick = tick
        pruneMemories(tick)
        if (!initialized) initialize()
        val scopeForTick = conditionScope()
        val candidates = tasksFor(currentActivity)
        for (candidate in candidates) {
            val task = candidate.task
            if (!conditionPasses(task.condition, scopeForTick)) continue
            val handled = runTask(task, tick, scopeForTick)
            if (handled != null) {
                lastTask = task
                taskStarts[task.name] = tick
                return BrainTickOutcome(task, candidate.priority, currentActivity, handled.switchedActivity)
            }
        }
        lastTask = null
        return BrainTickOutcome(null, null, currentActivity)
    }

    /** Ends the brain and executes the original `onRemove`/`undo` scripts. */
    fun shutdown() {
        for (id in appliedBehaviours) {
            val definition = registry[id] ?: continue
            runRemovalScripts(definition)
        }
        appliedBehaviours.clear()
        tasksByActivity.clear()
        memoryEntries.clear()
        taskStarts.clear()
        initialized = false
    }

    /** Switches the active original activity (used by commands and host code). */
    fun setActivity(activity: String): Boolean {
        val normalized = normalizeActivity(activity)
        if (normalized == currentActivity) return false
        currentActivity = normalized
        lastTask = null
        return true
    }

    fun taskStartedAt(taskName: String): Long? = taskStarts[taskName]

    private fun tasksFor(activity: String): List<PrioritizedBehaviourTask> {
        val result = mutableListOf<PrioritizedBehaviourTask>()
        tasksByActivity["core"]?.let(result::addAll)
        if (activity != "core") {
            tasksByActivity[activity]?.let(result::addAll)
        }
        return result.sortedWith(compareBy<PrioritizedBehaviourTask> { it.priority }.thenBy { it.task.name })
    }

    private data class TaskRun(val switchedActivity: Boolean)

    private fun runTask(task: BehaviourTask, tick: Long, scopeForTick: MolangScope): TaskRun? {
        taskHandler?.let { handler ->
            when (handler(task, this, tick)) {
                true -> return TaskRun(false)
                false -> return null
                null -> Unit
            }
        }
        val name = BehaviourData.normalizeTaskName(task.name)
        return when (name) {
            "run_script", "script" -> {
                val script = task.fields["script"] ?: return null
                val result = runScriptSafe(script) ?: return null
                if (result.asNumber() == 1.0) TaskRun(false) else null
            }
            "activity_change", "switch_activity" -> {
                val activity = task.fields["activity"] ?: return null
                val normalized = normalizeActivity(activity)
                if (normalized == currentActivity) return TaskRun(false)
                currentActivity = normalized
                lastTask = null
                TaskRun(true)
            }
            "memory_aspect" -> {
                val memory = task.fields["memory"] ?: return null
                val aspect = task.fields["aspect"]?.trim() ?: return null
                if (aspect.isEmpty()) return null
                aspectSetter?.invoke(aspect, hasMemory(memory))
                TaskRun(false)
            }
            else -> {
                unknownTasks.add(name)
                null
            }
        }
    }

    private fun conditionPasses(condition: String?, scopeForTick: MolangScope): Boolean {
        if (condition.isNullOrBlank()) return true
        return Molang.tryEval(condition, scopeForTick) > 0.5
    }

    private fun conditionScope(): MolangScope {
        if (resolved.variables.isEmpty()) return scope
        return scope.derive(resolved.variables.mapValues { (_, value) -> MoNumber(value) })
    }

    private fun installMemoryFunctions() {
        entity
            .method("has_memory_value") { args, _ ->
                val present = args.isNotEmpty() && args.all { hasMemory(it.asString()) }
                MoNumber(if (present) 1.0 else 0.0)
            }
            .method("lacks_memory_value") { args, _ ->
                val absent = args.none { hasMemory(it.asString()) }
                MoNumber(if (absent) 1.0 else 0.0)
            }
            .method("erase_memory") { args, _ ->
                args.forEach { eraseMemory(it.asString()) }
                MoNumber(1.0)
            }
            .method("set_uuid_memory") { args, _ ->
                val name = args.getOrNull(0)?.asString() ?: return@method MoNumber(0.0)
                val uuid = args.getOrNull(1)?.asString() ?: return@method MoNumber(0.0)
                if (uuid.isBlank()) return@method MoNumber(0.0)
                val expiry = args.getOrNull(2)?.asNumber()?.toLong() ?: -1L
                setMemory(name, MoString(uuid), if (expiry < 0) null else expiry)
                MoNumber(1.0)
            }
            .method("set_memory_value") { args, _ ->
                val name = args.getOrNull(0)?.asString() ?: return@method MoNumber(0.0)
                val value = args.getOrNull(1) ?: MoNumber(1.0)
                val expiry = args.getOrNull(2)?.asNumber()?.toLong() ?: -1L
                setMemory(name, value, if (expiry < 0) null else expiry)
                MoNumber(1.0)
            }
            .method("get_memory_value") { args, _ ->
                val name = args.getOrNull(0)?.asString() ?: return@method MoNumber(0.0)
                memoryValue(name) ?: MoNumber(0.0)
            }
            .method("get_position_memory") { args, _ ->
                val name = args.getOrNull(0)?.asString() ?: return@method MoNumber(0.0)
                memoryValue(name) ?: MoNumber(0.0)
            }
            .method("get_wander_control_memory") { _, _ -> wanderControl }
            .method("is_doing_activity") { args, _ ->
                val matches = args.any { normalizeActivity(it.asString()) == currentActivity }
                MoNumber(if (matches) 1.0 else 0.0)
            }
            .method("set_activity") { args, _ ->
                val activity = args.getOrNull(0)?.asString() ?: return@method MoNumber(0.0)
                setActivity(activity)
                MoNumber(1.0)
            }
    }

    fun hasMemory(name: String): Boolean = memoryValue(name) != null

    fun memoryValue(name: String): MoValue? {
        val key = normalizeMemory(name)
        val entry = memoryEntries[key] ?: return null
        val expiry = entry.expiresAtTick
        if (expiry != null && nowTick >= expiry) {
            memoryEntries.remove(key)
            return null
        }
        return entry.value
    }

    fun setMemory(name: String, value: MoValue = MoNumber(1.0), durationTicks: Long? = null) {
        val expiry = durationTicks?.let { nowTick + it.coerceAtLeast(1L) }
        memoryEntries[normalizeMemory(name)] = BrainMemoryEntry(value, expiry)
    }

    fun eraseMemory(name: String) {
        memoryEntries.remove(normalizeMemory(name))
    }

    private fun pruneMemories(tick: Long) {
        val iterator = memoryEntries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val expiry = entry.value.expiresAtTick ?: continue
            if (tick >= expiry) iterator.remove()
        }
    }

    private fun normalizeMemory(name: String): String =
        Identifier.tryParse(name.trim(), Identifier.COBBLEMON_NAMESPACE)?.toString()
            ?: name.trim().lowercase(Locale.ROOT)

    private fun normalizeActivity(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("minecraft:")
            .removePrefix("cobblemon:")

    /** The synthetic wander-control memory object used by original scripts. */
    val wanderControlMemory: MoObject get() = wanderControl
}
