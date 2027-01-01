import FlareAppleCore
@preconcurrency import KotlinSharedUI
import SwiftUI

public struct StatusAddReactionSheet: View {
    private let accountType: AccountType
    @Environment(\.dismiss) private var dismiss
    @StateObject private var presenter: KotlinPresenter<AddReactionState>
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    #endif

    public var body: some View {
        StatusAddReactionSheetLayout(
            state: presenter.state.emojis,
            prefersExplicitClose: prefersExplicitClose,
            onSelect: { emoji in
                presenter.state.select(emoji: emoji)
                dismiss()
            },
            onClose: {
                dismiss()
            }
        )
        #if os(iOS)
        .flareNavigationBarHidden()
        .flareStatusReactionPresentationDetents()
        .flarePresentationDragIndicatorVisible()
        .flarePresentationContentInteractionResizes()
        #endif
    }

    private var prefersExplicitClose: Bool {
        #if os(iOS)
        StatusReactionDismissPolicy.prefersExplicitClose(
            isCompactWidth: horizontalSizeClass == .compact,
            isMacOS: false
        )
        #else
        StatusReactionDismissPolicy.prefersExplicitClose(
            isCompactWidth: false,
            isMacOS: true
        )
        #endif
    }
}

struct StatusAddReactionSheetLayout: View {
    let state: UiState<EmojiData>
    let prefersExplicitClose: Bool
    let onSelect: (UiEmoji) -> Void
    let onClose: () -> Void

    var body: some View {
        StateView(state: state) { emojiData in
            EmojiPopup(
                data: emojiData,
                dismissAction: prefersExplicitClose ? .close(onClose) : .none,
                onItemClicked: onSelect
            )
        } loadingContent: {
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .overlay(alignment: .topTrailing) {
            if prefersExplicitClose, !isLoadedSuccess {
                EmojiDismissCloseButton(action: onClose)
                    .padding(.top, nonLoadedCloseTopPadding)
                    .padding(.trailing, 12)
            }
        }
    }

    private var isLoadedSuccess: Bool {
        if case .success = onEnum(of: state) {
            return true
        }
        return false
    }

    private var nonLoadedCloseTopPadding: CGFloat {
        #if os(iOS)
        14
        #else
        10
        #endif
    }
}

public extension StatusAddReactionSheet {
    init(
        accountType: AccountType,
        statusKey: MicroBlogKey
    ) {
        self.accountType = accountType
        self._presenter = .init(wrappedValue: .init(presenter: AddReactionPresenter(accountType: accountType, statusKey: statusKey)))
    }
}

#if os(iOS)
private extension View {
    @ViewBuilder
    func flareStatusReactionPresentationDetents() -> some View {
        if #available(iOS 16.0, *) {
            self.presentationDetents([.medium, .large])
        } else {
            self
        }
    }
}
#endif
