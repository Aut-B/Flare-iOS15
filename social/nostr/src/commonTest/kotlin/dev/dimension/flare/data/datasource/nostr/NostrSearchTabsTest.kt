package dev.dimension.flare.data.datasource.nostr

import dev.dimension.flare.common.SwitchingServiceManager
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.network.nostr.QuartzTestRelays
import dev.dimension.flare.data.network.nostr.nostrTestSigner
import dev.dimension.flare.data.network.nostr.rustNostrKeyFixtures
import dev.dimension.flare.data.network.nostr.service
import dev.dimension.flare.data.platform.NostrCredential
import dev.dimension.flare.data.platform.NostrSignerCredential
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.context.stopKoin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class NostrSearchTabsTest {
    private val account = MicroBlogKey(nostrTestSigner().pubKey, "nostr")
    private val credential =
        NostrCredential(
            pubkeyHex = account.id,
            signer =
                NostrSignerCredential.LocalKey(
                    rustNostrKeyFixtures
                        .first()
                        .getValue("nsec")
                        .jsonPrimitive.content,
                ),
        )

    @AfterTest
    fun tearDown() = stopKoin()

    @Test
    fun searchTabsReturnPostsAndUsersAndDisableRemoteSuggestions() =
        runTest {
            stopKoin()
            startKoin().koin.declare<CoroutineScope>(backgroundScope)
            QuartzTestRelays(this).use { network ->
                val credentials = MutableStateFlow(credential.copy(relays = network.relays.map { it.url }))
                val manager = SwitchingServiceManager(credentials, backgroundScope) { network.service(it) }
                NostrDataSource(account, credentials, manager).use { source ->
                    assertFalse(source.supportsRemoteSearchSuggestions)
                    assertEquals(listOf("posts", "users"), source.searchTabs("").map { it.id })

                    val tabs = source.searchTabs("nostr")
                    assertEquals(listOf("posts", "users"), tabs.map { it.id })
                    assertEquals(listOf(SearchTabKind.Timeline, SearchTabKind.Users), tabs.map { it.kind })
                    assertEquals(listOf(UiStrings.Posts, UiStrings.Users).map { it.asText() }, tabs.map { it.title })
                }
            }
        }
}
