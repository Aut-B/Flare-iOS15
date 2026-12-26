package dev.dimension.flare.buildlogic

import groovy.json.JsonSlurper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SelectLexiconsTest {
    @Test
    fun retainsOnlyReachableDefinitionsAndHandlesCycles() {
        val root = """{"lexicon":1,"id":"app.test.root","defs":{"main":{"type":"ref","ref":"app.test.model#view"}}}"""
        val model =
            """{"lexicon":1,"id":"app.test.model","defs":{"view":{"type":"union","refs":["#detail","app.test.root"]},"detail":{"type":"object","properties":{"ref":{"type":"ref","ref":"app.test.shared"}}},"unused":{"type":"object","properties":{"dead":{"type":"ref","ref":"app.test.dead"}}}}}"""
        val shared = """{"lexicon":1,"id":"app.test.shared","defs":{"main":{"type":"string"}}}"""
        val dead = """{"lexicon":1,"id":"app.test.dead","defs":{"main":{"type":"string"}}}"""
        val unrelated = """{"lexicon":1,"id":"app.test.unrelated","defs":{"main":{"type":"string"}}}"""

        val result = selectLexiconSchemas(listOf(root, model, shared, dead, unrelated), listOf("app.test.root"))

        assertEquals(setOf("app.test.root", "app.test.model", "app.test.shared"), result.keys)
        val parsedModel = JsonSlurper().parseText(result.getValue("app.test.model")) as Map<*, *>
        val modelDefs = parsedModel["defs"] as Map<*, *>
        assertEquals(setOf("view", "detail"), modelDefs.keys)
        assertFalse("unused" in modelDefs)
    }

    @Test
    fun parsesExplicitDefRootsAndStripsComments() {
        val parsed =
            parseLexiconRoots(
                listOf(
                    "# full line comment",
                    "   ",
                    "app.bsky.actor.defs#savedFeedsPref",
                    "app.bsky.actor.defs#savedFeedsPrefV2  # inline comment",
                    "app.bsky.feed.getTimeline # another comment",
                ),
            )
        assertEquals(
            listOf(
                "app.bsky.actor.defs#savedFeedsPref",
                "app.bsky.actor.defs#savedFeedsPrefV2",
                "app.bsky.feed.getTimeline",
            ),
            parsed,
        )
    }

    @Test
    fun doesNotTreatKnownValuesAsModelDependencies() {
        val schema = """{"lexicon":1,"id":"app.test.root","defs":{"main":{"type":"string","knownValues":["tools.unused.defs#reason"]}}}"""
        val result = selectLexiconSchemas(listOf(schema), listOf("app.test.root"))
        assertEquals(setOf("app.test.root"), result.keys)
    }

    @Test
    fun prunesPropertiesUnionsAndUnknownReplacementsBeforeReachability() {
        val query =
            """
            {
              "lexicon": 1,
              "id": "app.test.getThing",
              "defs": {
                "main": {
                  "type": "query",
                  "output": {
                    "encoding": "application/json",
                    "schema": {
                      "type": "object",
                      "required": ["item"],
                      "properties": {
                        "item": {"type": "ref", "ref": "app.test.defs#item"},
                        "logs": {
                          "type": "array",
                          "items": {"type": "union", "refs": ["app.test.defs#logKeep", "app.test.defs#logDrop"]}
                        },
                        "extra": {"type": "ref", "ref": "app.test.defs#unusedExtra"}
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        val defs =
            """
            {
              "lexicon": 1,
              "id": "app.test.defs",
              "defs": {
                "item": {
                  "type": "object",
                  "required": ["id"],
                  "properties": {
                    "id": {"type": "string"},
                    "prefs": {"type": "ref", "ref": "#prefs"},
                    "heavy": {"type": "ref", "ref": "#heavy"}
                  }
                },
                "prefs": {
                  "type": "array",
                  "items": {"type": "union", "refs": ["#prefA", "#prefB"]}
                },
                "prefA": {"type": "object", "properties": {"a": {"type": "string"}}},
                "prefB": {"type": "object", "properties": {"b": {"type": "string"}}},
                "heavy": {"type": "object", "properties": {"x": {"type": "string"}}},
                "logKeep": {"type": "object", "properties": {"k": {"type": "string"}}},
                "logDrop": {"type": "object", "properties": {"d": {"type": "string"}}},
                "unusedExtra": {"type": "object", "properties": {"u": {"type": "string"}}}
              }
            }
            """.trimIndent()

        val pruning =
            parseLexiconPruningConfig(
                """
                {
                  "omitProperties": {
                    "app.test.getThing#main": ["output.extra"],
                    "app.test.defs#item": ["heavy"]
                  },
                  "keepUnionRefs": {
                    "app.test.getThing#main:output.logs.items": ["app.test.defs#logKeep"]
                  },
                  "replaceWithUnknown": [
                    "app.test.defs#prefs:items"
                  ],
                  "replaceWithUnknownArray": [
                    "app.test.defs#item:prefs"
                  ]
                }
                """.trimIndent(),
            )

        val result =
            selectLexiconSchemas(
                schemas = listOf(query, defs),
                roots = listOf("app.test.getThing", "app.test.defs#prefA", "app.test.defs#prefs"),
                pruning = pruning,
            )

        val parsedDefs = (JsonSlurper().parseText(result.getValue("app.test.defs")) as Map<*, *>)["defs"] as Map<*, *>
        assertEquals(setOf("item", "prefs", "prefA", "logKeep"), parsedDefs.keys)

        val prefsItems = (parsedDefs["prefs"] as Map<*, *>)["items"] as Map<*, *>
        assertEquals("unknown", prefsItems["type"])

        val itemProps = (parsedDefs["item"] as Map<*, *>)["properties"] as Map<*, *>
        assertFalse("heavy" in itemProps)
        val itemPrefs = itemProps["prefs"] as Map<*, *>
        assertEquals("array", itemPrefs["type"])
        assertEquals("unknown", (itemPrefs["items"] as Map<*, *>)["type"])

        val parsedQuery = (JsonSlurper().parseText(result.getValue("app.test.getThing")) as Map<*, *>)["defs"] as Map<*, *>
        val outProps = (((parsedQuery["main"] as Map<*, *>)["output"] as Map<*, *>)["schema"] as Map<*, *>)["properties"] as Map<*, *>
        assertFalse("extra" in outProps)
        val logRefs = ((outProps["logs"] as Map<*, *>)["items"] as Map<*, *>)["refs"] as List<*>
        assertEquals(listOf("app.test.defs#logKeep"), logRefs)
    }

    @Test
    fun rejectsMissingRootsAndReferencedSchemas() {
        val schema = """{"lexicon":1,"id":"app.test.root","defs":{"main":{"type":"ref","ref":"app.test.missing"}}}"""
        for (root in listOf("app.test.root", "app.test.missing")) {
            val error = assertFailsWith<IllegalArgumentException> {
                selectLexiconSchemas(listOf(schema), listOf(root))
            }
            assertTrue(error.message.orEmpty().contains("app.test.missing"))
        }
    }

    @Test
    fun rejectsMissingDefinitionsAndInvalidPruningTargets() {
        val schema = """{"lexicon":1,"id":"app.test.root","defs":{"main":{"type":"ref","ref":"#missing"}}}"""
        val error = assertFailsWith<IllegalArgumentException> {
            selectLexiconSchemas(listOf(schema), listOf("app.test.root"))
        }
        assertTrue(error.message.orEmpty().contains("#missing"))

        val validObj = """{"lexicon":1,"id":"app.test.obj","defs":{"main":{"type":"object","properties":{"a":{"type":"string"}}}}}"""
        assertFailsWith<IllegalArgumentException> {
            selectLexiconSchemas(
                listOf(validObj),
                listOf("app.test.obj"),
                LexiconPruningConfig(omitProperties = mapOf("app.test.obj#main" to listOf("nonExistent"))),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            parseLexiconPruningConfig("""{"unknownSection": {}}""")
        }
    }
}
