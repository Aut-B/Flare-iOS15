import FlareAppleUI
import KotlinSharedUI
import SwiftUI

@MainActor
struct ProfileHeaderAccessorySignature: Equatable {
    let userState: String
    let relationState: String
    let followButtonState: String
    let isMeState: String
    let myAccountKey: String
    let accountSettingsAvailability: String
    let appearance: TimelineUIKitAppearance
    let dynamicTypeSize: DynamicTypeSize
    let horizontalSizeClass: UserInterfaceSizeClass?
    let showsTimelineDivider: Bool

    init(
        profileState: ProfileState,
        timelineAppearance: TimelineAppearance,
        dynamicTypeSize: DynamicTypeSize,
        horizontalSizeClass: UserInterfaceSizeClass?,
        showsTimelineDivider: Bool
    ) {
        self.init(
            userState: profileState.userState,
            relationState: profileState.relationState,
            followButtonState: profileState.followButtonState,
            isMe: profileState.isMe,
            myAccountKey: profileState.myAccountKey,
            accountSettingsAvailability: profileState.accountSettingsAvailability,
            timelineAppearance: timelineAppearance,
            dynamicTypeSize: dynamicTypeSize,
            horizontalSizeClass: horizontalSizeClass,
            showsTimelineDivider: showsTimelineDivider
        )
    }

    init(
        userState: UiState<UiProfile>,
        relationState: UiState<UiRelation>,
        followButtonState: UiState<FollowButtonState>,
        isMe: UiState<KotlinBoolean>,
        myAccountKey: UiState<MicroBlogKey>,
        accountSettingsAvailability: AccountSettingsAvailability,
        timelineAppearance: TimelineAppearance,
        dynamicTypeSize: DynamicTypeSize,
        horizontalSizeClass: UserInterfaceSizeClass?,
        showsTimelineDivider: Bool
    ) {
        self.userState = Self.userStateSignature(userState)
        self.relationState = Self.relationStateSignature(relationState)
        self.followButtonState = Self.followButtonStateSignature(followButtonState)
        isMeState = Self.isMeStateSignature(isMe)
        self.myAccountKey = Self.myAccountKeyStateSignature(myAccountKey)
        self.accountSettingsAvailability = "\(accountSettingsAvailability.canEditProfile)|\(accountSettingsAvailability.hasAccountSettings)"
        appearance = TimelineUIKitAppearance(
            timeline: timelineAppearance,
            preferredContentSizeCategory: FlareDynamicType.contentSizeCategory(for: dynamicTypeSize)
        )
        self.dynamicTypeSize = dynamicTypeSize
        self.horizontalSizeClass = horizontalSizeClass
        self.showsTimelineDivider = showsTimelineDivider
    }

    private static func userStateSignature(_ state: UiState<UiProfile>) -> String {
        switch onEnum(of: state) {
        case .error:
            "error"
        case .loading:
            "loading"
        case .success(let success):
            [
                "success",
                String(describing: success.data.key),
                success.data.name.raw,
                success.data.handle.display,
                success.data.avatar?.url ?? "",
                success.data.banner?.url ?? "",
                success.data.description_?.raw ?? "",
                String(describing: success.data.matrices.fansCount),
                String(describing: success.data.matrices.followsCount),
                String(describing: success.data.matrices.statusesCount),
            ].joined(separator: "|")
        }
    }

    private static func relationStateSignature(_ state: UiState<UiRelation>) -> String {
        switch onEnum(of: state) {
        case .error:
            "error"
        case .loading:
            "loading"
        case .success(let success):
            [
                "success",
                String(success.data.following),
                String(success.data.isFans),
                String(success.data.blocking),
                String(success.data.blockedBy),
                String(success.data.muted),
                String(success.data.hasPendingFollowRequestFromYou),
                String(success.data.hasPendingFollowRequestToYou),
            ].joined(separator: "|")
        }
    }

    private static func followButtonStateSignature(_ state: UiState<FollowButtonState>) -> String {
        switch onEnum(of: state) {
        case .error:
            "error"
        case .loading:
            "loading"
        case .success(let success):
            "success|\(success.data.id)"
        }
    }

    private static func isMeStateSignature(_ state: UiState<KotlinBoolean>) -> String {
        switch onEnum(of: state) {
        case .error:
            "error"
        case .loading:
            "loading"
        case .success(let success):
            "success|\(success.data.boolValue)"
        }
    }

    private static func myAccountKeyStateSignature(_ state: UiState<MicroBlogKey>) -> String {
        switch onEnum(of: state) {
        case .error:
            "error"
        case .loading:
            "loading"
        case .success(let success):
            "success|\(success.data.id.utf8.count):\(success.data.id)|\(success.data.host)"
        }
    }
}
