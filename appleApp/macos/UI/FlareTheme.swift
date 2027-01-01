import AppKit
import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import SwiftUI

struct FlareTheme<Content: View>: View {
    @ViewBuilder let content: () -> Content

    @Environment(\.dynamicTypeSize) private var systemDynamicTypeSize
    @State private var presenter = KotlinPresenter(presenter: EnvironmentSettingsPresenter())
    @State private var appSettings = AppSettings.companion.default
    @State private var globalAppearance: GlobalAppearance = GlobalAppearance.companion.Default
    @State private var timelineAppearance: TimelineAppearance = TimelineAppearance.companion.Default

    var body: some View {
        content()
            .networkStatus()
            .environment(\.aiConfig, appSettings.aiConfig)
            .environment(\.translateConfig, appSettings.translateConfig)
            .environment(\.appSettings, appSettings)
            .environment(\.globalAppearance, globalAppearance)
            .environment(\.timelineAppearance, timelineAppearance)
            .preferredColorScheme(
                globalAppearance.theme == .system ? nil : (globalAppearance.theme == .dark ? .dark : .light)
            )
            .dynamicTypeSize(
                FlareDynamicType.adjusted(systemDynamicTypeSize, fontSizeDiff: globalAppearance.fontSizeDiff)
            )
            .environment(\.openURL, OpenURLAction { url in
                .systemAction(url)
            })
            .onSuccessOf(of: presenter.state.appSettings) { newValue in
                appSettings = newValue
                timelineAppearance = timelineAppearance.withAppSettings(newValue)
            }
            .onSuccessOf(of: presenter.state.globalAppearance) { newValue in
                globalAppearance = newValue
            }
            .onSuccessOf(of: presenter.state.timelineAppearance) { newValue in
                timelineAppearance = newValue.withAppSettings(appSettings)
            }
    }
}

private extension TimelineAppearance {
    func withAppSettings(_ appSettings: AppSettings) -> TimelineAppearance {
        doCopy(
            avatarShape: avatarShape,
            showMedia: showMedia,
            showSensitiveContent: showSensitiveContent,
            expandContentWarning: expandContentWarning,
            expandMediaSize: expandMediaSize,
            limitSingleMediaHeight: limitSingleMediaHeight,
            mediaLayout: mediaLayout,
            limitMediaGridToNine: limitMediaGridToNine,
            videoAutoplay: videoAutoplay,
            showLinkPreview: showLinkPreview,
            compatLinkPreview: compatLinkPreview,
            showEmojiReactions: showEmojiReactions,
            showNumbers: showNumbers,
            postActionStyle: postActionStyle,
            postActionLayout: postActionLayout,
            postActionFixedWidth: postActionFixedWidth,
            fullWidthPost: fullWidthPost,
            absoluteTimestamp: absoluteTimestamp,
            showPlatformLogo: showPlatformLogo,
            timelineDisplayMode: timelineDisplayMode,
            galleryContentDisplay: galleryContentDisplay,
            aiConfig: TimelineAppearance.AiConfig(
                translation: true,
                tldr: appSettings.aiConfig.tldr,
                agent: appSettings.aiConfig.isAgentEnabled,
                showOriginalWithTranslation: appSettings.translateConfig.showOriginalWithTranslation
            ),
            lineLimit: lineLimit,
            showTranslateButton: showTranslateButton
        )
    }
}
