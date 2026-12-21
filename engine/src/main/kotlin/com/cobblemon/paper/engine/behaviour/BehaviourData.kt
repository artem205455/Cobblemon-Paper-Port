/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Generic loader for the original Cobblemon `behaviours/` brain-editor data
 * and `molang/` scripts. The Paper runtime uses the resolved task graph for
 * the original owned/pasture, wild, follower and scripted behaviours instead
 * of keeping a second hardcoded copy of the original task definitions.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.visual.MoNumber
import com.cobblemon.paper.engine.visual.MoObject
import com.cobblemon.paper.engine.visual.MoValue
import com.cobblemon.paper.engine.visual.Molang
import com.cobblemon.paper.engine.visual.MolangScope
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

/** One original behavior task, including its inline condition/parameters. */
data class BehaviourTask(
    val name: String,
    val condition: String? = null,
    val fields: Map<String, String> = emptyMap(),
)

data class PrioritizedBehaviourTask(
    val priority: Int,
    val task: BehaviourTask,
)

/**
 * One original behavior configuration (usually one entry of the `configurations`
 * array in a behavior JSON). All original configuration types are represented:
 * `apply_behaviours`, `add_tasks_to_activity`, `add_memories_and_sensors`,
 * `script`, `add_variables` and any future/unknown type kept in [raw].
 */
data class BehaviourConfiguration(
    val type: String,
    val condition: String? = null,
    val activity: String? = null,
    val behaviours: List<String> = emptyList(),
    val tasksByPriority: Map<Int, List<BehaviourTask>> = emptyMap(),
    val memories: List<String> = emptyList(),
    val sensors: List<String> = emptyList(),
    val script: List<String> = emptyList(),
    val executeEarly: Boolean = false,
    val variableDefinitions: List<Map<String, String>> = emptyList(),
    val raw: JsonObject = JsonObject(),
)

data class BehaviourDefinition(
    val id: Identifier,
    val name: String? = null,
    val description: String? = null,
    val entityType: String? = null,
    val visible: Boolean = true,
    val undo: List<String> = emptyList(),
    val onAdd: List<String> = emptyList(),
    val onRemove: List<String> = emptyList(),
    val configurations: List<BehaviourConfiguration> = emptyList(),
    val raw: JsonObject = JsonObject(),
)

/** Resolved task graph for one entity after evaluating behavior conditions. */
data class ResolvedBehaviour(
    val tasksByActivity: Map<String, List<PrioritizedBehaviourTask>> = emptyMap(),
    val memories: Set<String> = emptySet(),
    val sensors: Set<String> = emptySet(),
    val scripts: Set<String> = emptySet(),
    val earlyScripts: List<String> = emptyList(),
    val lateScripts: List<String> = emptyList(),
    val variables: Map<String, Double> = emptyMap(),
    val appliedBehaviours: Set<String> = emptySet(),
)

object BehaviourData {
    private val TASK_KEY_MAP = setOf("type", "condition")

    fun parse(id: Identifier, json: JsonObject): BehaviourDefinition {
        val configurations = mutableListOf<BehaviourConfiguration>()
        json.get("configurations")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
            if (!element.isJsonObject) return@forEach
            parseConfiguration(element.asJsonObject)?.let(configurations::add)
        }
        return BehaviourDefinition(
            id = id,
            name = json.stringValue("name"),
            description = json.stringValue("description"),
            entityType = json.stringValue("entityType"),
            visible = json.boolValue("visible") ?: true,
            undo = json.stringOrList("undo"),
            onAdd = json.stringOrList("onAdd"),
            onRemove = json.stringOrList("onRemove"),
            configurations = configurations,
            raw = json,
        )
    }

    fun parseConfiguration(json: JsonObject): BehaviourConfiguration? {
        val type = json.stringValue("type")?.trim()?.lowercase(Locale.ROOT) ?: return null
        val tasksByPriority = linkedMapOf<Int, List<BehaviourTask>>()
        json.get("tasksByPriority")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (rawPriority, list) ->
            val priority = rawPriority.trim().toIntOrNull() ?: 0
            if (!list.isJsonArray) return@forEach
            val tasks = list.asJsonArray.mapNotNull(::parseTask)
            if (tasks.isNotEmpty()) tasksByPriority[priority] = tasks
        }
        val variables = mutableListOf<Map<String, String>>()
        json.get("variables")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
            if (!element.isJsonObject) return@forEach
            val map = linkedMapOf<String, String>()
            for ((key, value) in element.asJsonObject.entrySet()) {
                value.primitiveString()?.let { map[key] = it }
            }
            if (map.isNotEmpty()) variables.add(map)
        }
        return BehaviourConfiguration(
            type = type,
            condition = json.stringValue("condition"),
            activity = json.stringValue("activity"),
            behaviours = json.stringList("behaviours"),
            tasksByPriority = tasksByPriority,
            memories = json.stringList("memories"),
            sensors = json.stringList("sensors"),
            script = json.stringOrList("script"),
            executeEarly = json.boolValue("executeEarly") ?: false,
            variableDefinitions = variables,
            raw = json,
        )
    }

    fun parseTask(element: JsonElement): BehaviourTask? {
        if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            val name = normalizeTaskName(element.asString)
            return if (name.isEmpty()) null else BehaviourTask(name)
        }
        if (!element.isJsonObject) return null
        val json = element.asJsonObject
        val name = normalizeTaskName(json.stringValue("type") ?: return null)
        if (name.isEmpty()) return null
        val fields = linkedMapOf<String, String>()
        for ((key, value) in json.entrySet()) {
            if (key in TASK_KEY_MAP) continue
            value.primitiveString()?.let { fields[key] = it }
        }
        return BehaviourTask(
            name = name,
            condition = json.stringValue("condition"),
            fields = fields,
        )
    }

    fun normalizeTaskName(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).removePrefix("cobblemon:")

    fun normalizeId(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).removePrefix("cobblemon:")

    /** Loads every original behavior definition listed in the generated JAR index. */
    fun loadFromClasspath(
        indexPath: String = "META-INF/cobblemon/paper/behaviour-files.txt",
    ): BehaviourRegistry {
        val definitions = linkedMapOf<String, BehaviourDefinition>()
        val paths = linkedMapOf<String, String>()
        val stream = BehaviourData::class.java.classLoader.getResourceAsStream(indexPath)
            ?: return BehaviourRegistry(definitions, paths)
        val entries = stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }
        for (entry in entries) {
            val resource = BehaviourData::class.java.classLoader
                .getResourceAsStream("data/cobblemon/behaviours/$entry") ?: continue
            val json = try {
                resource.bufferedReader(Charsets.UTF_8).use {
                    JsonParser.parseReader(it).asJsonObject
                }
            } catch (_: RuntimeException) {
                continue
            }
            val file = entry.substringAfterLast('/').removeSuffix(".json")
            if (file.isBlank()) continue
            val id = Identifier.cobblemon(file.lowercase(Locale.ROOT))
            val definition = try {
                parse(id, json)
            } catch (_: RuntimeException) {
                null
            } ?: continue
            definitions[id.path] = definition
            paths[id.path] = entry
        }
        return BehaviourRegistry(definitions, paths)
    }
}

class BehaviourRegistry(
    val definitions: Map<String, BehaviourDefinition>,
    private val pathsById: Map<String, String> = emptyMap(),
) {
    companion object {
        fun loadFromClasspath(
            indexPath: String = "META-INF/cobblemon/paper/behaviour-files.txt",
        ): BehaviourRegistry = BehaviourData.loadFromClasspath(indexPath)
    }

    operator fun get(id: String): BehaviourDefinition? =
        definitions[BehaviourData.normalizeId(id)]

    fun all(): Collection<BehaviourDefinition> = definitions.values

    fun size(): Int = definitions.size

    /** Resolves the original condition/task graph for a set of behavior ids. */
    fun resolve(
        behaviourIds: List<String>,
        variables: Map<String, Double>,
        maxDepth: Int = 32,
    ): ResolvedBehaviour = resolve(behaviourIds, MolangScope.legacy(variables), maxDepth)

    /**
     * Resolves the original condition/task graph using the full MoLang scope
     * (`q`/`query` objects, strings, arrays, methods and host functions).
     */
    fun resolve(
        behaviourIds: List<String>,
        scope: MolangScope,
        maxDepth: Int = 32,
        filterTaskConditions: Boolean = true,
    ): ResolvedBehaviour {
        val resolver = Resolver(this, scope, maxDepth, filterTaskConditions)
        for (id in behaviourIds) resolver.applyBehaviour(id, 0)
        return resolver.result()
    }

    /**
     * Resolves the auto behaviors of an entity type (for example
     * `cobblemon:pokemon`): every definition under `behaviours/<entity>/auto/`.
     */
    fun autoBehaviours(entityType: String): List<BehaviourDefinition> {
        val entity = BehaviourData.normalizeId(entityType).substringAfter('/')
        return definitions.values.filter { definition ->
            val path = pathsById[definition.id.path] ?: return@filter false
            if (!path.contains("/auto/")) return@filter false
            val raw = definition.raw.stringValue("entityType")?.let { BehaviourData.normalizeId(it) }
                ?: path.substringBefore('/').let { BehaviourData.normalizeId(it) }
            raw == entity || raw.substringAfter(':') == entity
        }
    }

    fun resolveAuto(
        entityType: String,
        variables: Map<String, Double>,
    ): ResolvedBehaviour = resolveAuto(entityType, MolangScope.legacy(variables))

    fun resolveAuto(
        entityType: String,
        scope: MolangScope,
    ): ResolvedBehaviour = resolve(
        autoBehaviours(entityType).map { it.id.path },
        scope,
    )

    private class Resolver(
        private val registry: BehaviourRegistry,
        private val scope: MolangScope,
        private val maxDepth: Int,
        private val filterTaskConditions: Boolean,
    ) {
        private val tasks = linkedMapOf<String, MutableList<PrioritizedBehaviourTask>>()
        private val memories = linkedSetOf<String>()
        private val sensors = linkedSetOf<String>()
        private val scripts = linkedSetOf<String>()
        private val earlyScripts = mutableListOf<String>()
        private val lateScripts = mutableListOf<String>()
        private val applied = linkedSetOf<String>()
        private val localVariables = linkedMapOf<String, Double>()

        fun result(): ResolvedBehaviour = ResolvedBehaviour(
            tasksByActivity = tasks.mapValues { (_, list) ->
                list.sortedWith(compareBy<PrioritizedBehaviourTask> { it.priority }.thenBy { it.task.name })
            },
            memories = memories,
            sensors = sensors,
            scripts = scripts,
            earlyScripts = earlyScripts,
            lateScripts = lateScripts,
            variables = LinkedHashMap(localVariables),
            appliedBehaviours = applied,
        )

        fun applyBehaviour(rawId: String, depth: Int) {
            if (depth > maxDepth) return
            val id = BehaviourData.normalizeId(rawId)
            if (id.isEmpty()) return
            val definition = registry[id] ?: return
            if (!applied.add(id)) return
            for (configuration in definition.configurations) {
                if (!conditionPasses(configuration.condition)) continue
                applyConfiguration(configuration, depth)
            }
        }

        fun applyConfiguration(configuration: BehaviourConfiguration, depth: Int) {
            when (configuration.type) {
                "apply_behaviours" -> {
                    for (behaviour in configuration.behaviours) {
                        applyBehaviour(behaviour, depth + 1)
                    }
                }
                "add_tasks_to_activity" -> {
                    val activity = normalizeActivity(configuration.activity ?: "idle")
                    val list = tasks.getOrPut(activity) { mutableListOf() }
                    for ((priority, entries) in configuration.tasksByPriority) {
                        for (task in entries) {
                            if (!filterTaskConditions || conditionPasses(task.condition)) {
                                list.add(PrioritizedBehaviourTask(priority, task))
                            }
                        }
                    }
                }
                "add_memories_and_sensors" -> {
                    configuration.memories.forEach { memories.add(BehaviourData.normalizeId(it)) }
                    configuration.sensors.forEach { sensors.add(BehaviourData.normalizeId(it)) }
                }
                "add_memories" -> {
                    configuration.memories.forEach { memories.add(BehaviourData.normalizeId(it)) }
                }
                "add_sensors" -> {
                    configuration.sensors.forEach { sensors.add(BehaviourData.normalizeId(it)) }
                }
                "script", "run_script" -> {
                    configuration.script.forEach { script ->
                        scripts.add(script)
                        if (configuration.executeEarly) {
                            earlyScripts.add(script)
                        } else {
                            lateScripts.add(script)
                        }
                    }
                }
                "add_variables" -> {
                    for (variable in configuration.variableDefinitions) {
                        val name = variable["variableName"]?.takeIf { it.isNotBlank() } ?: continue
                        val default = variable["defaultValue"]?.trim()?.toDoubleOrNull() ?: 0.0
                        localVariables.putIfAbsent(name, default)
                    }
                }
                "set_variables" -> {
                    configuration.raw.get("variableValues")
                        ?.takeIf { it.isJsonObject }
                        ?.asJsonObject
                        ?.entrySet()
                        ?.forEach { (key, value) ->
                            val number = value.primitiveString()?.toDoubleOrNull() ?: return@forEach
                            localVariables[key] = number
                        }
                }
            }
        }

        private fun conditionPasses(condition: String?): Boolean {
            if (condition.isNullOrBlank()) return true
            if (localVariables.isEmpty()) return Molang.tryEval(condition, scope) > 0.5
            val child = scope.derive(localVariables.mapValues { (_, value) -> MoNumber(value) })
            return Molang.tryEval(condition, child) > 0.5
        }

        private fun normalizeActivity(raw: String): String =
            raw.trim().lowercase(Locale.ROOT)
                .removePrefix("minecraft:")
                .removePrefix("cobblemon:")
    }
}

/** Loads and evaluates the original `molang/` scripts copied into the JAR. */
object MolangScripts {
    private val scripts: Map<String, String> by lazy { load() }

    private fun load(): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val stream = MolangScripts::class.java.classLoader
            .getResourceAsStream("META-INF/cobblemon/paper/molang-files.txt") ?: return result
        val entries = stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }
        for (entry in entries) {
            val resource = MolangScripts::class.java.classLoader
                .getResourceAsStream("data/cobblemon/molang/$entry") ?: continue
            val text = resource.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val id = entry.removeSuffix(".molang")
            val fileName = id.substringAfterLast('/')
            result[id] = text
            result[entry] = text
            result[fileName] = text
            result["cobblemon:$fileName"] = text
            result["cobblemon:$id"] = text
        }
        return result
    }

    /** Number of original `.molang` files loaded from the JAR. */
    fun count(): Int = scripts.values.toSet().size

    fun get(id: String): String? {
        val trimmed = id.trim()
        scripts[trimmed]?.let { return it }
        val withoutNamespace = trimmed.substringAfter(':', trimmed)
        scripts[withoutNamespace]?.let { return it }
        val baseName = withoutNamespace.substringAfterLast('/')
        scripts[baseName]?.let { return it }
        scripts["data/cobblemon/molang/$withoutNamespace"]?.let { return it }
        return null
    }

    /**
     * Resolves an original script identifier (`cobblemon:apply_fox_properties`)
     * or an inline MoLang expression/script list entry.
     */
    fun resolveSource(scriptOrId: String): String? {
        get(scriptOrId)?.let { return it }
        val trimmed = scriptOrId.trim()
        if (trimmed.isEmpty()) return null
        val looksLikeScript = trimmed.contains(';') ||
            trimmed.contains('=') ||
            trimmed.contains('(') ||
            trimmed.startsWith("q.") ||
            trimmed.startsWith("query.") ||
            trimmed.startsWith("v.") ||
            trimmed.startsWith("t.") ||
            trimmed.startsWith("c.") ||
            trimmed.startsWith("context.")
        return if (looksLikeScript) trimmed else null
    }

    /**
     * Executes an original script or inline MoLang script with the full
     * runtime. Script arguments are exposed as `context.arg_1`, `arg_2`, ...
     * just like the original `run_script` function.
     */
    fun execute(scriptOrId: String, args: List<MoValue>, scope: MolangScope): MoValue? {
        val source = resolveSource(scriptOrId) ?: return null
        if (args.isNotEmpty()) {
            val context = scope.context
            if (context is MoObject) {
                args.forEachIndexed { index, value -> context.members["arg_${index + 1}"] = value }
            }
        }
        return Molang.executeNested(source, scope)
    }

    fun execute(scriptOrId: String, scope: MolangScope): MoValue? =
        execute(scriptOrId, emptyList(), scope)

    /**
     * Compatibility entry point that executes a script against the old flat
     * numeric variable map. The full runtime supports the original scripts;
     * this wrapper is retained for existing callers and tests.
     */
    fun execute(id: String, variables: MutableMap<String, Double>): Boolean {
        val script = get(id) ?: return false
        val scope = MolangScope.legacyMutable(variables)
        Molang.executeNested(script, scope)
        return true
    }
}

private fun JsonObject.stringValue(name: String): String? =
    get(name)?.primitiveString()

private fun JsonObject.boolValue(name: String): Boolean? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return when {
        primitive.isBoolean -> primitive.asBoolean
        primitive.isString -> primitive.asString.trim().lowercase(Locale.ROOT) == "true"
        primitive.isNumber -> primitive.asInt > 0
        else -> null
    }
}

private fun JsonObject.stringList(name: String): List<String> {
    val element = get(name) ?: return emptyList()
    if (!element.isJsonArray) return emptyList()
    return element.asJsonArray.mapNotNull { item ->
        if (item.isJsonPrimitive && item.asJsonPrimitive.isString) item.asString else null
    }
}

private fun JsonObject.stringOrList(name: String): List<String> {
    val element = get(name) ?: return emptyList()
    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
        return listOf(element.asString)
    }
    if (!element.isJsonArray) return emptyList()
    return element.asJsonArray.mapNotNull { item ->
        if (item.isJsonPrimitive && item.asJsonPrimitive.isString) item.asString else null
    }
}

private fun JsonElement.primitiveString(): String? {
    if (!isJsonPrimitive) return null
    val primitive = asJsonPrimitive
    return when {
        primitive.isString -> primitive.asString
        primitive.isNumber -> primitive.asString
        primitive.isBoolean -> primitive.asBoolean.toString()
        else -> null
    }
}
