#!/usr/bin/env python3
"""Verify that the mandatory JUnit test suites actually executed successfully."""

from pathlib import Path
import sys
import xml.etree.ElementTree as ET

EXPECTED = {
    "engine": {
        "com.cobblemon.paper.engine.stats.StatsTest": 3,
        "com.cobblemon.paper.engine.data.PokemonJsonCodecTest": 12,
        "com.cobblemon.paper.engine.storage.PlayerStoresTest": 7,
        "com.cobblemon.paper.engine.storage.PokemonProgressTest": 3,
        "com.cobblemon.paper.engine.storage.FilePokemonStoreRepositoryTest": 4,
        "com.cobblemon.paper.engine.starter.StarterSelectorTest": 3,
        "com.cobblemon.paper.engine.visual.VisualAnimationTest": 6,
        "com.cobblemon.paper.engine.visual.SnowstormParticlesTest": 6,
        "com.cobblemon.paper.engine.visual.MolangEngineTest": 5,
        "com.cobblemon.paper.engine.item.HeldItemEffectsTest": 3,
        "com.cobblemon.paper.engine.loot.DropTableTest": 2,
        "com.cobblemon.paper.engine.moves.MoveTemplatesTest": 4,
        "com.cobblemon.paper.engine.evolution.EvolutionTest": 7,
        "com.cobblemon.paper.engine.breeding.BreedingTest": 5,
        "com.cobblemon.paper.engine.items.GameItemsTest": 7,
        "com.cobblemon.paper.engine.npc.NpcTest": 2,
        "com.cobblemon.paper.engine.pokedex.PokedexTest": 3,
        "com.cobblemon.paper.engine.spawning.SpawnerTest": 5,
        "com.cobblemon.paper.engine.tags.TagRegistryTest": 2,
        "com.cobblemon.paper.engine.catching.CaptureCalculatorTest": 4,
        "com.cobblemon.paper.engine.battles.BattleRequestTest": 3,
        "com.cobblemon.paper.engine.battles.ShowdownBattleTest": 5,
        "com.cobblemon.paper.engine.riding.RidingTest": 2,
        "com.cobblemon.paper.engine.movement.FollowerNavigationTest": 7,
        "com.cobblemon.paper.engine.movement.FollowerDataTest": 1,
        "com.cobblemon.paper.engine.cooking.CookingTest": 3,
        "com.cobblemon.paper.engine.data.LegacyPokemonImportTest": 4,
        "com.cobblemon.paper.engine.data.LegacyStoreImporterTest": 5,
        "com.cobblemon.paper.engine.behaviour.WildDataTest": 4,
        "com.cobblemon.paper.engine.behaviour.WildControllerTest": 6,
        "com.cobblemon.paper.engine.behaviour.WildForagingTest": 9,
        "com.cobblemon.paper.engine.behaviour.AlphaLevelMatchingTest": 3,
        "com.cobblemon.paper.engine.behaviour.OwnedBehaviourTest": 12,
        "com.cobblemon.paper.engine.behaviour.BehaviourDataTest": 7,
        "com.cobblemon.paper.engine.behaviour.BehaviourBrainTest": 5,
        "com.cobblemon.paper.engine.pokemon.PokemonLifecycleTest": 8,
        "com.cobblemon.paper.engine.behaviour.SaccharineLeafRulesTest": 3,
    },
    "storage-mysql": {
        "com.cobblemon.paper.storage.mysql.MysqlConfigTest": 4,
        "com.cobblemon.paper.storage.mysql.MysqlPokemonStoreRepositoryTest": 12,
    },
    "plugin": {
        "com.cobblemon.paper.plugin.config.ConfigTextTest": 4,
        "com.cobblemon.paper.plugin.session.PlayerSessionTest": 6,
        "com.cobblemon.paper.plugin.gameplay.GameplayServiceTest": 5,
        "com.cobblemon.paper.plugin.resource.GeneratedResourcePackTest": 5,
        "com.cobblemon.paper.plugin.resource.ResourcePackBuildServiceTest": 6,
        "com.cobblemon.paper.plugin.duel.DuelPayloadsTest": 3,
        "com.cobblemon.paper.plugin.duel.DuelFlowTest": 1,
    },
    "duel-protocol": {
        "com.cobblemon.paper.duel.protocol.DuelProtocolTest": 4,
        "com.cobblemon.paper.duel.state.DuelStateTest": 10,
    },
    "velocity": {
        "com.cobblemon.paper.velocity.DuelCoordinatorTest": 8,
    },
}

def fail(message: str) -> None:
    print(f"ERROR: {message}", file=sys.stderr)
    sys.exit(1)

def main() -> int:
    total_tests = 0
    for module, expected_classes in EXPECTED.items():
        results_dir = Path(module) / "build" / "test-results" / "test"
        if not results_dir.is_dir():
            fail(f"missing test results directory: {results_dir}")
        xml_files = sorted(results_dir.glob("TEST-*.xml"))
        if not xml_files:
            fail(f"no JUnit XML reports found in {results_dir}")

        counts: dict[str, int] = {}
        for xml_file in xml_files:
            root = ET.parse(xml_file).getroot()
            suites = list(root) if root.tag == "testsuites" else [root]
            for suite in suites:
                if suite.tag != "testsuite":
                    continue
                name = suite.attrib.get("name", "")
                tests = int(suite.attrib.get("tests", "0"))
                failures = int(suite.attrib.get("failures", "0"))
                errors = int(suite.attrib.get("errors", "0"))
                skipped = int(suite.attrib.get("skipped", "0"))
                if failures or errors:
                    fail(f"{name} reported failures={failures}, errors={errors}")
                if skipped:
                    fail(f"{name} reported skipped={skipped}; all mandatory tests must run")
                if tests <= 0:
                    fail(f"{name} reported zero tests")
                counts[name] = counts.get(name, 0) + tests
                total_tests += tests

        for class_name, minimum in expected_classes.items():
            actual = counts.get(class_name, 0)
            if actual < minimum:
                fail(f"{class_name}: expected at least {minimum} executed tests, found {actual}")

        print(f"{module}: {sum(counts.values())} tests across {len(counts)} test classes")

    if total_tests <= 0:
        fail("no tests executed")
    print(f"All mandatory tests executed successfully ({total_tests} total).")
    return 0

if __name__ == "__main__":
    sys.exit(main())
