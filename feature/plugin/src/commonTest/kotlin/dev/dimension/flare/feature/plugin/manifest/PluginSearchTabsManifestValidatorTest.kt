package dev.dimension.flare.feature.plugin.manifest

import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.installer.validatePluginCatalogs
import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginSearchTabsManifestValidatorTest {
    @Test
    fun rejectsSearchTabsAndSearchPageAndSuggestOnApiVersion1() {
        val base = PluginJsonV1.decodeFromString<PluginManifestV1>(BASE_SEARCH_MANIFEST_V1)

        val withSearchTabsAndSearchPage =
            base.copy(
                platform =
                    base.socialPlatform.copy(
                        capabilities =
                            mapOf(
                                PluginAbiV1.Capabilities.SEARCH to
                                    CapabilityManifestV1(
                                        operations = mapOf("searchPage" to CapabilityOperationManifestV1()),
                                    ),
                            ),
                        searchTabs =
                            listOf(
                                SearchTabManifestV1(
                                    id = "posts",
                                    title = PluginTextV1.Literal("Posts"),
                                    kind = SearchTabKindV1.Timeline,
                                ),
                            ),
                    ),
            )
        val searchTabsResult = withSearchTabsAndSearchPage.validate()
        assertFalse(searchTabsResult.isValid)
        assertTrue(searchTabsResult.errors.any { it.code == "capability.version" })
        assertTrue(searchTabsResult.errors.any { it.code == "searchTab.version" })

        val withSuggestOnly =
            base.copy(
                platform =
                    base.socialPlatform.copy(
                        capabilities =
                            mapOf(
                                PluginAbiV1.Capabilities.SEARCH to
                                    CapabilityManifestV1(
                                        operations = mapOf("suggest" to CapabilityOperationManifestV1()),
                                    ),
                            ),
                    ),
            )
        val suggestResult = withSuggestOnly.validate()
        assertFalse(suggestResult.isValid)
        assertTrue(suggestResult.errors.any { it.code == "capability.version" })
    }

    @Test
    fun requiresPairedSearchTabsAndSearchPage() {
        val base = PluginJsonV1.decodeFromString<PluginManifestV1>(BASE_SEARCH_MANIFEST_V1).copy(apiVersion = 2)

        val tabsWithoutSearchPage =
            base.copy(
                platform =
                    base.socialPlatform.copy(
                        capabilities =
                            mapOf(
                                PluginAbiV1.Capabilities.SEARCH to
                                    CapabilityManifestV1(
                                        operations = mapOf("posts" to CapabilityOperationManifestV1()),
                                    ),
                            ),
                        searchTabs =
                            listOf(
                                SearchTabManifestV1(
                                    id = "posts",
                                    title = PluginTextV1.Literal("Posts"),
                                    kind = SearchTabKindV1.Timeline,
                                ),
                            ),
                    ),
            )
        val tabsOnlyResult = tabsWithoutSearchPage.validate()
        assertFalse(tabsOnlyResult.isValid)
        assertTrue(tabsOnlyResult.errors.any { it.code == "searchTab.capability" })

        val searchPageWithoutTabs =
            base.copy(
                platform =
                    base.socialPlatform.copy(
                        capabilities =
                            mapOf(
                                PluginAbiV1.Capabilities.SEARCH to
                                    CapabilityManifestV1(
                                        operations = mapOf("searchPage" to CapabilityOperationManifestV1()),
                                    ),
                            ),
                        searchTabs = emptyList(),
                    ),
            )
        val opOnlyResult = searchPageWithoutTabs.validate()
        assertFalse(opOnlyResult.isValid)
        assertTrue(opOnlyResult.errors.any { it.code == "searchTab.capability" })
    }

    @Test
    fun validatesUniqueTabIdsAndFilterDefaultOptionId() {
        val validManifest =
            PluginJsonV1.decodeFromString<PluginManifestV1>(
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 2,
                  "id": "dev.example.search",
                  "version": "1.0.0",
                  "name": "Search Example",
                  "platform": {
                    "id": "SearchExample",
                    "name": "Search Example",
                    "capabilities": {
                      "flare.datasource.search/v1": {
                        "operations": {
                          "searchPage": { "directions": ["refresh", "older"] },
                          "suggest": {}
                        }
                      }
                    },
                    "searchTabs": [
                      {
                        "id": "top",
                        "title": { "key": "search.tab.top", "fallback": "Top" },
                        "kind": "timeline",
                        "filter": {
                          "options": [
                            { "id": "all", "title": { "key": "search.filter.all", "fallback": "All" } },
                            { "id": "recent", "title": { "key": "search.filter.recent", "fallback": "Recent" } }
                          ],
                          "defaultOptionId": "all"
                        },
                        "parameters": { "scope": "global" }
                      },
                      { "id": "media", "title": "Media", "kind": "gallery" },
                      { "id": "users", "title": "Users", "kind": "users" },
                      { "id": "tags", "title": "Tags", "kind": "hashtags" }
                    ]
                  }
                }
                """.trimIndent(),
            )
        val validTable =
            PluginMethodTableV1(
                apiVersion = 2,
                methods = setOf("capabilities.search.searchPage", "capabilities.search.suggest"),
            )
        assertTrue(validManifest.validate(validTable).isValid)
        assertEquals(
            setOf("capabilities.search.searchPage", "capabilities.search.suggest"),
            validManifest.requiredMethods(),
        )
        assertEquals(
            listOf(
                SearchTabKindV1.Timeline,
                SearchTabKindV1.Gallery,
                SearchTabKindV1.Users,
                SearchTabKindV1.Hashtags,
            ),
            validManifest.socialPlatform.searchTabs.map(SearchTabManifestV1::kind),
        )

        assertFailsWith<IllegalArgumentException> {
            validatePluginCatalogs(
                validManifest,
                mapOf("en" to mapOf("search.tab.top" to "Top", "search.filter.all" to "All")),
            )
        }
        validatePluginCatalogs(
            validManifest,
            mapOf(
                "en" to
                    mapOf(
                        "search.tab.top" to "Top",
                        "search.filter.all" to "All",
                        "search.filter.recent" to "Recent",
                    ),
            ),
        )

        val duplicateTabId =
            validManifest.copy(
                platform =
                    validManifest.socialPlatform.copy(
                        searchTabs =
                            listOf(
                                validManifest.socialPlatform.searchTabs[0],
                                validManifest.socialPlatform.searchTabs[0].copy(kind = SearchTabKindV1.Gallery),
                            ),
                    ),
            )
        assertTrue(duplicateTabId.validate().errors.any { it.code == "id.duplicate" })

        val emptyOptions =
            validManifest.copy(
                platform =
                    validManifest.socialPlatform.copy(
                        searchTabs =
                            listOf(
                                SearchTabManifestV1(
                                    id = "top",
                                    title = PluginTextV1.Literal("Top"),
                                    kind = SearchTabKindV1.Timeline,
                                    filter = SearchTabFilterManifestV1(options = emptyList(), defaultOptionId = "all"),
                                ),
                            ),
                    ),
            )
        assertTrue(emptyOptions.validate().errors.any { it.code == "searchTab.filter.options" })

        val missingDefault =
            validManifest.copy(
                platform =
                    validManifest.socialPlatform.copy(
                        searchTabs =
                            listOf(
                                SearchTabManifestV1(
                                    id = "top",
                                    title = PluginTextV1.Literal("Top"),
                                    kind = SearchTabKindV1.Timeline,
                                    filter =
                                        SearchTabFilterManifestV1(
                                            options = listOf(SearchTabFilterOptionManifestV1("recent", PluginTextV1.Literal("Recent"))),
                                            defaultOptionId = "missing",
                                        ),
                                ),
                            ),
                    ),
            )
        assertTrue(missingDefault.validate().errors.any { it.code == "searchTab.filter.default" })

        val duplicateOptionId =
            validManifest.copy(
                platform =
                    validManifest.socialPlatform.copy(
                        searchTabs =
                            listOf(
                                SearchTabManifestV1(
                                    id = "top",
                                    title = PluginTextV1.Literal("Top"),
                                    kind = SearchTabKindV1.Timeline,
                                    filter =
                                        SearchTabFilterManifestV1(
                                            options =
                                                listOf(
                                                    SearchTabFilterOptionManifestV1("dup", PluginTextV1.Literal("One")),
                                                    SearchTabFilterOptionManifestV1("dup", PluginTextV1.Literal("Two")),
                                                ),
                                            defaultOptionId = "dup",
                                        ),
                                ),
                            ),
                    ),
            )
        assertTrue(duplicateOptionId.validate().errors.any { it.code == "id.duplicate" })
    }

    @Test
    fun v1LegacyPostsAndProfilesStillValid() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(BASE_SEARCH_MANIFEST_V1)
        val table =
            PluginMethodTableV1(
                apiVersion = 1,
                methods = setOf("capabilities.search.posts", "capabilities.search.profiles"),
            )
        val result = manifest.validate(table)
        assertTrue(result.isValid, result.errors.joinToString())
    }
}

private const val BASE_SEARCH_MANIFEST_V1 =
    """
    {
      "schemaVersion": 1,
      "apiVersion": 1,
      "id": "dev.example.search",
      "version": "1.0.0",
      "name": "Search Example",
      "platform": {
        "id": "SearchExample",
        "name": "Search Example",
        "capabilities": {
          "flare.datasource.search/v1": {
            "operations": {
              "posts": { "directions": ["refresh", "older"] },
              "profiles": { "directions": ["refresh", "older"] }
            }
          }
        }
      }
    }
    """
