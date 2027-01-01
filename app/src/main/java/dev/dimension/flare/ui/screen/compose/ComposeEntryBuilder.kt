package dev.dimension.flare.ui.screen.compose

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.component.composeFabContainerTransformMetadata
import dev.dimension.flare.ui.component.composeModalDialogMetadata
import dev.dimension.flare.ui.presenter.compose.ComposeStatus
import dev.dimension.flare.ui.route.Route

internal fun EntryProviderScope<NavKey>.composeEntryBuilder(
    navigate: (Route) -> Unit,
    onBack: () -> Unit,
) {
    entry<Route.Compose.New>(
        metadata = composeFabContainerTransformMetadata(),
    ) {
        ComposeScreen(
            onBack = onBack,
            accountType = null,
            onOpenDraftBox = {
                navigate(Route.DraftBox)
            },
        )
    }

    entry<Route.Compose.Draft>(
        metadata = composeModalDialogMetadata(),
    ) { args ->
        ComposeScreen(
            onBack = onBack,
            accountType = null,
            draftGroupId = args.draftGroupId,
            onOpenDraftBox = {
                navigate(Route.DraftBox)
            },
        )
    }

    entry<Route.Compose.Reply>(
        metadata = composeModalDialogMetadata(),
    ) { args ->
        ComposeScreen(
            onBack = onBack,
            status = ComposeStatus.Reply(args.statusKey),
            accountType = AccountType.Specific(accountKey = args.accountKey),
            onOpenDraftBox = {
                navigate(Route.DraftBox)
            },
        )
    }

    entry<Route.Compose.Quote>(
        metadata = composeModalDialogMetadata(),
    ) { args ->
        ComposeScreen(
            onBack = onBack,
            status = ComposeStatus.Quote(args.statusKey),
            accountType = AccountType.Specific(accountKey = args.accountKey),
            initialText = args.initialText,
            onOpenDraftBox = {
                navigate(Route.DraftBox)
            },
        )
    }

    entry<Route.Compose.VVOReplyComment>(
        metadata = composeModalDialogMetadata(),
    ) { args ->
        ComposeScreen(
            onBack = onBack,
            accountType = AccountType.Specific(accountKey = args.accountKey),
            status = ComposeStatus.VVOComment(args.replyTo, args.rootId),
            onOpenDraftBox = {
                navigate(Route.DraftBox)
            },
        )
    }

    entry<Route.DraftBox> {
        DraftBoxScreen(
            onBack = onBack,
            onEdit = { draftGroupId ->
                navigate(Route.Compose.Draft(draftGroupId = draftGroupId))
            },
        )
    }
}
