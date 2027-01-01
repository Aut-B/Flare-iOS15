import FlareAppleCore
import KotlinSharedUI
import SwiftUI

public enum CommonProfileHeaderConstants {
    public static let headerHeight: CGFloat = 200
    public static let avatarSize: CGFloat = 96
}

nonisolated public struct AccountSettingsMenuAction: Equatable, Sendable {
    public let title: UiStrings
    public let icon: UiIcon

    public init(title: UiStrings, icon: UiIcon) {
        self.title = title
        self.icon = icon
    }
}

nonisolated public enum AccountEditEntryPolicy {
    public static func profileHeaderButtonTitle(
        isMe: UiState<KotlinBoolean>,
        availability: AccountSettingsAvailability
    ) -> UiStrings? {
        guard case .success(let isMeState) = onEnum(of: isMe),
              isMeState.data.boolValue else {
            return nil
        }
        if availability.canEditProfile {
            return .accountEditProfile
        }
        if availability.hasAccountSettings {
            return .accountSettingsTitle
        }
        return nil
    }

    public static func accountManagementMenuAction(
        item: AccountsStateAccountItem
    ) -> AccountSettingsMenuAction? {
        guard item.account.platformAvailable else {
            return nil
        }
        let availability = item.accountSettingsAvailability
        if availability.canEditProfile {
            return AccountSettingsMenuAction(title: .accountEditTitle, icon: .edit)
        }
        if availability.hasAccountSettings {
            return AccountSettingsMenuAction(title: .accountSettingsTitle, icon: .settings)
        }
        return nil
    }
}

private extension FollowButtonState {
    var titleKey: LocalizedStringKey {
        switch onEnum(of: self) {
        case .blocked:
            "relation_blocked"
        case .following:
            "relation_following"
        case .requested:
            "relation_requested"
        case .requestFollow:
            "relation_request_follow"
        case .follow:
            "misskey_channel_follow"
        }
    }
}

public struct CommonProfileHeader: View {
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.profileUsesPlainStyle) private var profileUsesPlainStyle
    @Environment(\.profileHeaderCardBelowBanner) private var cardBelowBanner
    @Environment(\.translateConfig) private var translateConfig
    @Environment(\.openURL) private var openURL
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    #endif

    private let user: UiProfile
    private let relation: UiState<UiRelation>
    private let followButtonState: UiState<FollowButtonState>
    private let isMe: UiState<KotlinBoolean>
    private let bannerTopInset: CGFloat
    private let showsFollowButton: Bool
    private let showTranslate: Bool
    private let accountSettingsAvailability: AccountSettingsAvailability
    private let onEditAccountClick: (() -> Void)?
    private let onFollowClick: (FollowButtonState) -> Void
    private let onFollowingClick: () -> Void
    private let onFansClick: () -> Void

    public init(
        user: UiProfile,
        relation: UiState<UiRelation>,
        followButtonState: UiState<FollowButtonState>,
        isMe: UiState<KotlinBoolean>,
        bannerTopInset: CGFloat = 0,
        showsFollowButton: Bool = true,
        showTranslate: Bool = true,
        accountSettingsAvailability: AccountSettingsAvailability = AccountSettingsAvailability(canEditProfile: false, hasAccountSettings: false),
        onEditAccountClick: (() -> Void)? = nil,
        onFollowClick: @escaping (FollowButtonState) -> Void,
        onFollowingClick: @escaping () -> Void,
        onFansClick: @escaping () -> Void
    ) {
        self.user = user
        self.relation = relation
        self.followButtonState = followButtonState
        self.isMe = isMe
        self.bannerTopInset = bannerTopInset
        self.showsFollowButton = showsFollowButton
        self.showTranslate = showTranslate
        self.accountSettingsAvailability = accountSettingsAvailability
        self.onEditAccountClick = onEditAccountClick
        self.onFollowClick = onFollowClick
        self.onFollowingClick = onFollowingClick
        self.onFansClick = onFansClick
    }

    private var headerHeight: CGFloat {
        CommonProfileHeaderConstants.headerHeight + bannerTopInset
    }

    public var body: some View {
        ZStack(alignment: .top) {
            if let banner = user.banner {
                Color.clear.overlay {
                    NetworkImage(data: banner)
                        .frame(height: headerHeight)
                        .onTapGesture {
                            if let url = URL(
                                string: DeeplinkRoute.Media.MediaImage(
                                    uri: banner.url,
                                    previewUrl: nil,
                                    customHeaders: banner.customHeaders,
                                    proxy: banner.proxy
                                    ).toUri()
                            ) {
                                openURL.callAsFunction(url)
                            }
                        }
                        .accessibilityLabel(
                            Text(
                                verbatim: String(
                                    format: FlareAppleUILocalization.string(
                                        "profile_banner",
                                        fallback: "Profile banner for %@"
                                    ),
                                    user.name.raw
                                )
                            )
                        )
                }
                .frame(height: headerHeight)
                .clipped()
            } else {
                // 无 banner 时不再硬留 200pt（微博主页无 banner 会遗留一大片空区域），收缩为 0。
                Rectangle()
                    .foregroundColor(.clear)
                    .frame(height: 0)
            }
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    VStack {
                        Spacer()
                            .frame(
                                height: user.banner == nil
                                    ? 8
                                    : headerHeight - CommonProfileHeaderConstants.avatarSize / 2
                            )
                        AvatarView(data: user.avatar)
                            .frame(width: CommonProfileHeaderConstants.avatarSize, height: CommonProfileHeaderConstants.avatarSize)
                            .onTapGesture {
                                if let avatar = user.avatar,
                                   let url = URL(
                                       string: DeeplinkRoute.Media.MediaImage(
                                           uri: avatar.url,
                                           previewUrl: nil,
                                           customHeaders: avatar.customHeaders,
                                           proxy: avatar.proxy
                                           ).toUri()
                                   ) {
                                    openURL.callAsFunction(url)
                                }
                            }
                            .accessibilityLabel(
                                Text(
                                    verbatim: String(
                                        format: FlareAppleUILocalization.string(
                                            "profile_picture",
                                            fallback: "Profile picture for %@"
                                        ),
                                        user.name.raw
                                    )
                                )
                            )
                    }
                    Spacer()
                    VStack {
                        Spacer()
                            .frame(height: user.banner == nil ? 8 : headerHeight)
                        if let onEditAccountClick,
                           let buttonTitle = AccountEditEntryPolicy.profileHeaderButtonTitle(
                               isMe: isMe,
                               availability: accountSettingsAvailability
                           ) {
                            Button(action: onEditAccountClick) {
                                Text(buttonTitle.text)
                            }
                            .buttonStyle(.bordered)
                        } else if showsFollowButton, case .success(let data) = onEnum(of: isMe), !data.data.boolValue {
                            switch onEnum(of: followButtonState) {
                            case .success(let buttonState):
                                VStack(spacing: 4) {
                                    followButton(state: buttonState.data) {
                                        onFollowClick(buttonState.data)
                                    }
                                    .id(buttonState.data.id)
                                    .transition(.opacity.combined(with: .scale(scale: 0.92)))

                                    if case .success(let relationState) = onEnum(of: relation), relationState.data.isFans {
                                        Text("relation_is_fans", bundle: FlareAppleUILocalization.bundle)
                                            .font(.caption)
                                            .flareSecondaryText()
                                            .multilineTextAlignment(.center)
                                    }
                                }
                                .animation(.interactiveSpring(response: 0.25, dampingFraction: 0.86), value: buttonState.data.id)
                            case .loading:
                                Button(action: {}, label: {
                                    Text("#loading", bundle: FlareAppleUILocalization.bundle)
                                })
                                .buttonStyle(.borderedProminent)
                                .redacted(reason: .placeholder)
                            case .error:
                                EmptyView()
                            }
                        }
                    }
                }

                if shouldWrapContentInCard {
                    ListCardView {
                        content
                            .padding()
                    }
                } else {
                    content
                }
            }
            .padding(.horizontal)
            .modifier(ProfileHeaderBodyCard(enabled: cardBelowBanner, bannerHeight: headerHeight))
        }
    }

    private var shouldWrapContentInCard: Bool {
        guard !profileUsesPlainStyle else { return false }
        #if os(iOS)
        return horizontalSizeClass == .compact && timelineDisplayMode != .plain
        #else
        return timelineDisplayMode != .plain
        #endif
    }

    @ViewBuilder
    private func followButton(state: FollowButtonState, action: @escaping () -> Void) -> some View {
        switch onEnum(of: state) {
        case .blocked:
            Button(action: action) {
                Text(state.titleKey, bundle: FlareAppleUILocalization.bundle)
            }
            .accentColor(.red)
            .buttonStyle(.borderedProminent)
        case .following, .requested:
            Button(action: action) {
                Text(state.titleKey, bundle: FlareAppleUILocalization.bundle)
            }
            .buttonStyle(.bordered)
        case .follow, .requestFollow:
            Button(action: action) {
                Text(state.titleKey, bundle: FlareAppleUILocalization.bundle)
            }
            .buttonStyle(.borderedProminent)
        }
    }

    private var content: some View {
        VStack(
            alignment: .leading,
            spacing: 8
        ) {
            RichText(text: user.name, usesDisplayNameFont: true)
                .font(.title2.weight(.bold))
                .frame(maxWidth: .infinity, alignment: .leading)
                .textSelection(.enabled)
            HStack {
                Text(user.handle.display)
                    .font(.subheadline)
                    .foregroundColor(.gray)
                    .textSelection(.enabled)
                ForEach(0..<user.mark.count, id: \.self) { index in
                    let mark = user.mark[index]
                    switch mark {
                    case .cat:
                        Image(fontAwesome: .cat)
                            .accessibilityLabel(Text("profile_mark_cat", bundle: FlareAppleUILocalization.bundle))
                    case .verified:
                        Image(fontAwesome: .circleCheck)
                            .accessibilityLabel(Text("profile_mark_verified", bundle: FlareAppleUILocalization.bundle))
                    case .locked:
                        Image(fontAwesome: .lock)
                            .accessibilityLabel(Text("profile_mark_locked", bundle: FlareAppleUILocalization.bundle))
                    case .bot:
                        Image(fontAwesome: .robot)
                            .accessibilityLabel(Text("profile_mark_bot", bundle: FlareAppleUILocalization.bundle))
                    }
                }
            }
            let descriptions = user.visibleDescriptions(showOriginal: translateConfig.showOriginalWithTranslation).filter { !$0.isEmpty }
            let translationBar = showTranslate ? user.translationBar : nil
            if translationBar != nil || !descriptions.isEmpty {
                let isBilingual = descriptions.count > 1
                VStack(alignment: .leading, spacing: 4) {
                    if let bar = translationBar {
                        TranslationBarView(state: bar)
                    }
                    if !descriptions.isEmpty {
                        VStack(alignment: .leading, spacing: isBilingual ? BilingualStyleMetrics.spacing : 8) {
                            ForEach(Array(descriptions.enumerated()), id: \.offset) { index, desc in
                                let isOriginalInBilingual = isBilingual && index == 0
                                RichText(text: desc)
                                    .if(isOriginalInBilingual) { view in
                                        view.bilingualOriginalStyle()
                                    }
                                    .lineSpacing(1)
                                    .textSelection(.enabled)
                                if isOriginalInBilingual {
                                    BilingualDividerView()
                                }
                            }
                        }
                    }
                }
            }

            if let bottomContent = user.bottomContent {
                switch onEnum(of: bottomContent) {
                case .fields(let data):
                    FieldsView(fields: data.fields)
                case .iconify(let data):
                    IconFieldView(data: data)
                }
            }

            MatrixView(
                followCount: user.matrices.followsCountHumanized,
                fansCount: user.matrices.fansCountHumanized,
                onFollowingClick: onFollowingClick,
                onFansClick: onFansClick
            )
        }
    }
}

/// Draws a post-style card behind everything below the full-bleed banner. The card is a
/// background layer so the avatar can straddle the banner and the card without clipping.
private struct ProfileHeaderBodyCard: ViewModifier {
    let enabled: Bool
    let bannerHeight: CGFloat

    func body(content: Content) -> some View {
        if enabled {
            content
                // Match the 16pt side padding at the bottom of the card.
                .padding(.bottom)
                .flareTextBackground(.flareSecondarySystemGroupedBackground)
                .background(alignment: .top) {
                    // Square top edge so the card meets the banner without a corner gap.
                    FlareUnevenRoundedRectangle(
                        cornerRadii: FlareRectangleCornerRadii(
                            bottomLeading: ListCardMetrics.cornerRadius,
                            bottomTrailing: ListCardMetrics.cornerRadius
                        ),
                        style: .continuous
                    )
                    .fill(Color.flareSecondarySystemGroupedBackground)
                    .padding(.top, bannerHeight)
                }
                .padding(.horizontal, TimelineHorizontalInsets.card)
        } else {
            content
        }
    }
}

public struct ProfileHeader: View {
    private let user: UiState<UiProfile>
    private let relation: UiState<UiRelation>
    private let followButtonState: UiState<FollowButtonState>
    private let isMe: UiState<KotlinBoolean>
    private let bannerTopInset: CGFloat
    private let showTranslate: Bool
    private let accountSettingsAvailability: AccountSettingsAvailability
    private let onEditAccountClick: (() -> Void)?
    private let onFollowClick: (UiProfile, FollowButtonState) -> Void
    private let onFollowingClick: (MicroBlogKey) -> Void
    private let onFansClick: (MicroBlogKey) -> Void

    public init(
        user: UiState<UiProfile>,
        relation: UiState<UiRelation>,
        followButtonState: UiState<FollowButtonState>,
        isMe: UiState<KotlinBoolean>,
        bannerTopInset: CGFloat = 0,
        showTranslate: Bool = true,
        accountSettingsAvailability: AccountSettingsAvailability = AccountSettingsAvailability(canEditProfile: false, hasAccountSettings: false),
        onEditAccountClick: (() -> Void)? = nil,
        onFollowClick: @escaping (UiProfile, FollowButtonState) -> Void,
        onFollowingClick: @escaping (MicroBlogKey) -> Void,
        onFansClick: @escaping (MicroBlogKey) -> Void
    ) {
        self.user = user
        self.relation = relation
        self.followButtonState = followButtonState
        self.isMe = isMe
        self.bannerTopInset = bannerTopInset
        self.showTranslate = showTranslate
        self.accountSettingsAvailability = accountSettingsAvailability
        self.onEditAccountClick = onEditAccountClick
        self.onFollowClick = onFollowClick
        self.onFollowingClick = onFollowingClick
        self.onFansClick = onFansClick
    }

    public var body: some View {
        switch onEnum(of: user) {
        case .error:
            Text("error", bundle: FlareAppleUILocalization.bundle)
        case .loading:
            CommonProfileHeader(
                user: createSampleUser(),
                relation: relation,
                followButtonState: followButtonState,
                isMe: isMe,
                bannerTopInset: bannerTopInset,
                showTranslate: showTranslate,
                accountSettingsAvailability: accountSettingsAvailability,
                onEditAccountClick: nil,
                onFollowClick: { _ in },
                onFollowingClick: {},
                onFansClick: {}
            )
            .redacted(reason: .placeholder)
        case .success(let data):
            ProfileHeaderSuccess(
                user: data.data,
                relation: relation,
                followButtonState: followButtonState,
                isMe: isMe,
                bannerTopInset: bannerTopInset,
                showTranslate: showTranslate,
                accountSettingsAvailability: accountSettingsAvailability,
                onEditAccountClick: onEditAccountClick,
                onFollowClick: { followButtonState in onFollowClick(data.data, followButtonState) },
                onFollowingClick: onFollowingClick,
                onFansClick: onFansClick
            )
        }
    }
}

public struct ProfileHeaderSuccess: View {
    private let user: UiProfile
    private let relation: UiState<UiRelation>
    private let followButtonState: UiState<FollowButtonState>
    private let isMe: UiState<KotlinBoolean>
    private let bannerTopInset: CGFloat
    private let showTranslate: Bool
    private let accountSettingsAvailability: AccountSettingsAvailability
    private let onEditAccountClick: (() -> Void)?
    private let onFollowClick: (FollowButtonState) -> Void
    private let onFollowingClick: (MicroBlogKey) -> Void
    private let onFansClick: (MicroBlogKey) -> Void

    public init(
        user: UiProfile,
        relation: UiState<UiRelation>,
        followButtonState: UiState<FollowButtonState>,
        isMe: UiState<KotlinBoolean>,
        bannerTopInset: CGFloat = 0,
        showTranslate: Bool = true,
        accountSettingsAvailability: AccountSettingsAvailability = AccountSettingsAvailability(canEditProfile: false, hasAccountSettings: false),
        onEditAccountClick: (() -> Void)? = nil,
        onFollowClick: @escaping (FollowButtonState) -> Void,
        onFollowingClick: @escaping (MicroBlogKey) -> Void,
        onFansClick: @escaping (MicroBlogKey) -> Void
    ) {
        self.user = user
        self.relation = relation
        self.followButtonState = followButtonState
        self.isMe = isMe
        self.bannerTopInset = bannerTopInset
        self.showTranslate = showTranslate
        self.accountSettingsAvailability = accountSettingsAvailability
        self.onEditAccountClick = onEditAccountClick
        self.onFollowClick = onFollowClick
        self.onFollowingClick = onFollowingClick
        self.onFansClick = onFansClick
    }

    public var body: some View {
        CommonProfileHeader(
            user: user,
            relation: relation,
            followButtonState: followButtonState,
            isMe: isMe,
            bannerTopInset: bannerTopInset,
            showTranslate: showTranslate,
            accountSettingsAvailability: accountSettingsAvailability,
            onEditAccountClick: onEditAccountClick,
            onFollowClick: onFollowClick,
            onFollowingClick: {
                onFollowingClick(user.key)
            },
            onFansClick: {
                onFansClick(user.key)
            }
        )
    }
}

public struct MatrixView: View {
    private let followCount: String
    private let fansCount: String
    private let onFollowingClick: () -> Void
    private let onFansClick: () -> Void

    public init(
        followCount: String,
        fansCount: String,
        onFollowingClick: @escaping () -> Void,
        onFansClick: @escaping () -> Void
    ) {
        self.followCount = followCount
        self.fansCount = fansCount
        self.onFollowingClick = onFollowingClick
        self.onFansClick = onFansClick
    }

    public var body: some View {
        HStack {
            HStack {
                Text(followCount)
                Text("matrix_following", bundle: FlareAppleUILocalization.bundle)
            }
            .onTapGesture {
                onFollowingClick()
            }
            HStack {
                Text(fansCount)
                Text("matrix_followers", bundle: FlareAppleUILocalization.bundle)
            }
            .onTapGesture {
                onFansClick()
            }
        }
        .font(.caption)
        .flareSecondaryText()
    }
}

public struct IconFieldView: View {
    private let data: UiProfileBottomContentIconify

    public init(data: UiProfileBottomContentIconify) {
        self.data = data
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(data.items.keys), id: \.name) { key in
                let value = data.items[key]
                Label(
                    title: {
                        if let text = value {
                            RichText(text: text)
                                .font(.body)
                        }
                    },
                    icon: {
                        switch key {
                        case .location:
                            Image(fontAwesome: .locationDot)
                                .accessibilityLabel(Text("profile_field_location", bundle: FlareAppleUILocalization.bundle))
                        case .url:
                            Image(fontAwesome: .globe)
                                .accessibilityLabel(Text("profile_field_website", bundle: FlareAppleUILocalization.bundle))
                        case .verify:
                            Image(fontAwesome: .circleCheck)
                                .accessibilityLabel(Text("profile_field_verified_link", bundle: FlareAppleUILocalization.bundle))
                        }
                    }
                )
            }
        }
    }
}

public struct FieldsView: View {
    private let fields: [String: UiRichText]

    public init(fields: [String: UiRichText]) {
        self.fields = fields
    }

    public var body: some View {
        if fields.count > 0 {
            VStack(alignment: .leading, spacing: 8) {
                let keys = fields.map {
                    $0.key
                }
                ForEach(0..<keys.count, id: \.self) { index in
                    let key = keys[index]
                    Text(key)
                        .flarePrimaryText()
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .font(.caption)
                        .flareSecondaryText()
                    if let richText = fields[key] {
                        RichText(text: richText)
                            .lineSpacing(1)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .font(.body)
                    }
                    if index != keys.count - 1 {
                        Divider()
                    }
                }
                .padding(.horizontal)
            }
            .padding(.vertical)
            .flareTextBackground(.flareSecondarySystemBackground)
            .background(Color.flareSecondarySystemBackground)
            .clipShape(RoundedRectangle(cornerRadius: 8))
        } else {
            EmptyView()
        }
    }
}
