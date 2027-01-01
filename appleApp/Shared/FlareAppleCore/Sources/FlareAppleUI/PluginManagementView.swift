import FlareAppleCore
@preconcurrency import KotlinSharedUI
import Foundation
import SwiftUI
import UniformTypeIdentifiers
import NavigationBackport

#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

public struct PluginManagementView<MarketplaceDestination: Hashable>: View {
    @Environment(\.timelineAppearance.aiConfig.agent) private var agentEnabled
    @State private var facade: PluginAppleFacadeV1
    @StateObject private var presenter: KotlinPresenter<PluginManagementStateV1>
    @State private var importsPlugin = false
    @State private var checkingUpdates = false
    private var isRefreshing: Bool { presenter.state.busy || checkingUpdates }
    private let marketplaceDestination: MarketplaceDestination?
    private let onOpenMarketplace: (() -> Void)?
    private let onCreateWithAI: () -> Void
    private var showsGitHubInstall: Bool { presenter.state.gitHubInstall != nil }
    @State private var gitHubURL = ""
    @State private var addDefaultTabs = true
    @State private var settingsPluginId: String?
    @State private var extensionPluginId: String?
    @State private var pendingUninstallId: String?
    @State private var pendingUninstallName: String?
    #if os(macOS)
    @State private var showsDevelopment = false
    #endif

    public init(
        marketplaceDestination: MarketplaceDestination,
        onCreateWithAI: @escaping () -> Void
    ) {
        self.marketplaceDestination = marketplaceDestination
        self.onOpenMarketplace = nil
        self.onCreateWithAI = onCreateWithAI
        let facade = PluginAppleFacadeV1()
        _facade = State(initialValue: facade)
        _presenter = StateObject(wrappedValue: KotlinPresenter(presenter: facade))
    }

    public init(
        onOpenMarketplace: (() -> Void)? = nil,
        onCreateWithAI: @escaping () -> Void
    ) where MarketplaceDestination == Never {
        self.marketplaceDestination = nil
        self.onOpenMarketplace = onOpenMarketplace
        self.onCreateWithAI = onCreateWithAI
        let facade = PluginAppleFacadeV1()
        _facade = State(initialValue: facade)
        _presenter = StateObject(wrappedValue: KotlinPresenter(presenter: facade))
    }

    public var body: some View {
        List { installedSections }
            .refreshable { await checkUpdates() }
            #if os(macOS)
            .safeAreaInset(edge: .top, spacing: 0) { installedActions }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .padding(.horizontal, MacPluginLayout.pagePadding)
            .padding(.top, 6)
            #endif
            .navigationTitle(String(localized: "settings_plugins_title"))
            #if os(iOS)
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    addMenu
                    marketplaceButton.labelStyle(.iconOnly)
                    maintenanceMenu.labelStyle(.iconOnly)
                }
            }
            #endif
            .fileImporter(
                isPresented: $importsPlugin,
                allowedContentTypes: [UTType(filenameExtension: "fpp") ?? .data],
                allowsMultipleSelection: false,
                onCompletion: importPlugin
            )
            .sheet(isPresented: Binding(get: { settingsPluginId != nil }, set: { if !$0 { settingsPluginId = nil } })) {
                if let settingsPluginId { PluginSettingsView(pluginId: settingsPluginId) }
            }
            .sheet(isPresented: Binding(get: { extensionPluginId != nil }, set: { if !$0 { extensionPluginId = nil } })) {
                if let extensionPluginId { PluginExtensionView(pluginId: extensionPluginId) }
            }
            .task {
                await checkUpdates(forceRefresh: false)
            }
            .sheet(isPresented: Binding(
                get: { showsGitHubInstall },
                set: { visible in
                    if !visible && showsGitHubInstall { Task { try? await facade.cancelInstall() } }
                }
            )) {
                gitHubInstallSheet
            }
            .modifier(PluginInstallPresentationModifier(
                pendingInstall: presenter.state.pendingInstall,
                needsRepositoryDownloadConfirmation: presenter.state.needsRepositoryDownloadConfirmation,
                busy: presenter.state.busy,
                suppressParentDialogs: showsGitHubInstall,
                onConfirmInstall: { addDefaultTabs in
                    try? await facade.confirmInstall(addDefaultTabs: addDefaultTabs)
                },
                onCancelInstall: {
                    try? await facade.cancelInstall()
                },
                onConfirmDownload: {
                    try? await facade.confirmRepositoryDownload()
                },
                onCancelDownload: {
                    try? await facade.cancelRepositoryDownload()
                }
            ))
            .alert(
                "plugin_uninstall_confirm_title",
                isPresented: Binding(
                    get: { pendingUninstallId != nil },
                    set: { visible in
                        if !visible {
                            pendingUninstallId = nil
                            pendingUninstallName = nil
                        }
                    }
                )
            ) {
                Button("Cancel", role: .cancel) {
                    pendingUninstallId = nil
                    pendingUninstallName = nil
                }
                .disabled(presenter.state.busy)
                Button("plugin_uninstall", role: .destructive) {
                    guard let pluginId = pendingUninstallId else { return }
                    pendingUninstallId = nil
                    pendingUninstallName = nil
                    Task { try? await facade.uninstall(pluginId: pluginId) }
                }
                .disabled(presenter.state.busy)
            } message: {
                Text(
                    String(
                        format: presenter.state.authoredPlugins.contains { $0.id == pendingUninstallId } ? String(localized: "plugin_ai_delete_message") : String(localized: "plugin_uninstall_confirm_message"),
                        pendingUninstallName ?? ""
                    )
                )
            }
    }

    #if os(macOS)
    // The Settings window reserves its toolbar for pane selection.
    private var installedActions: some View {
        HStack(spacing: 8) {
            Spacer()
            Button {
                Task { await checkUpdates() }
            } label: {
                Label {
                    Text("Refresh")
                } icon: {
                    Image(fontAwesome: .arrowsRotate)
                }
            }
            .labelStyle(.iconOnly)
            .help("Refresh")
            .disabled(isRefreshing || !presenter.state.plugins.contains { $0.sourceUrl != nil })
            addActions
            marketplaceButton
            maintenanceMenu.menuStyle(.borderedButton)
        }
        .buttonStyle(.bordered)
        .controlSize(.small)
        .labelStyle(.titleAndIcon)
        .disabled(presenter.state.busy)
        .padding(.horizontal, MacPluginLayout.nativeRowInset)
        .padding(.vertical, 8)
    }
    #endif

    @MainActor
    private func checkUpdates(forceRefresh: Bool = true) async {
        guard !isRefreshing else { return }
        checkingUpdates = true
        defer { checkingUpdates = false }
        try? await facade.checkUpdates(forceRefresh: forceRefresh)
    }

    @ViewBuilder
    private var installedSections: some View {
        let state = presenter.state
        #if os(macOS)
        let issues = state.issues.filter { !state.canRebuildIndex || $0.code != "index.corrupt" }
        if isRefreshing {
            ProgressView()
                .controlSize(.small)
                .frame(maxWidth: .infinity)
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
                .accessibilityLabel(Text("Refresh"))
        }
        #else
        let issues = state.issues
        #endif
        Section {
            #if os(macOS)
            GroupBox {
                betaNotice.padding(4)
            }
            .flareTextBackground(.flareSystemGroupedBackground)
            .listRowBackground(Color.clear)
            .listRowInsets(MacPluginLayout.rowInsets)
            .listRowSeparator(.hidden)
            #else
            betaNotice
            #endif
        }
        #if os(macOS)
        if showsDevelopment || presenter.state.development.directory != nil {
            developmentSection
        }
        #endif

        #if os(macOS)
        if let error = state.error, !state.items.isEmpty || state.canRebuildIndex {
            Section { macPluginOperationNotice(error) }
        }
        if state.canRebuildIndex && !state.items.isEmpty {
            Section {
                macPluginNotice("plugin_list_unavailable", detail: Text("plugin_issue_index_corrupt")) {
                    rebuildIndexButton
                }
            }
        }
        #else
        if let error = state.error {
            Section {
                Label {
                    Text("plugin_operation_failed")
                } icon: {
                    Image(fontAwesome: .circleExclamation)
                }
                .foregroundStyle(.red)
                Text(String(error.prefix(512))).font(.caption)
            }
        }
        #endif

        if !issues.isEmpty || !state.runtimeIssues.isEmpty {
            Section("plugin_issues") {
                ForEach(Array(issues.enumerated()), id: \.offset) { _, issue in
                    Text(issue.code == "update.failed" ? "\(issue.pluginId ?? ""): \(issue.message.prefix(512))" : issueText(issue.code))
                        .foregroundStyle(.red)
                }
                ForEach(state.runtimeIssues, id: \.pluginId) { issue in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(issue.pluginId)
                            Text(runtimeIssueText(issue.code))
                                .font(.caption)
                                .flareSecondaryText()
                        }
                        Spacer()
                        Button("plugin_retry") {
                            Task { try? await facade.retryRuntime(pluginId: issue.pluginId) }
                        }
                        .disabled(presenter.state.busy)
                    }
                }
            }
        }

        if state.items.isEmpty {
            #if os(macOS)
            macInstalledState(state).macPluginStateRow()
            #else
            BackportContentUnavailableView {
                Label {
                    Text("plugin_empty")
                } icon: {
                    Image(fontAwesome: .puzzlePiece)
                }
            } description: {
                Text("settings_plugins_subtitle")
            }
            .flareTextBackground(.flareSystemGroupedBackground)
            .listRowBackground(Color.clear)
            #endif
        } else {
            Section {
                ForEach(state.items, id: \.pluginId) { plugin in
                    pluginRow(plugin)
                }
            }
        }
    }

    #if os(macOS)
    @ViewBuilder
    private func macInstalledState(_ state: PluginManagementStateV1) -> some View {
        if state.canRebuildIndex {
            ContentUnavailableView {
                Label("plugin_list_unavailable", systemImage: "exclamationmark.triangle")
            } description: {
                Text("plugin_issue_index_corrupt")
            } actions: {
                rebuildIndexButton.buttonStyle(.borderedProminent)
            }
        } else if let error = state.error {
            ContentUnavailableView {
                Label("plugin_operation_failed_title", systemImage: "exclamationmark.triangle")
            } description: {
                Text(verbatim: String(error.prefix(512))).textSelection(.enabled)
            }
        } else {
            ContentUnavailableView {
                Label {
                    Text("plugin_empty")
                } icon: {
                    Image(fontAwesome: .puzzlePiece)
                }
            } description: {
                Text("plugin_empty_install_hint")
            }
        }
    }
    #endif

    @ViewBuilder
    private var marketplaceButton: some View {
        let label = Label {
            Text("plugin_marketplace")
        } icon: {
            Image(fontAwesome: .store)
        }
        if let marketplaceDestination {
            NBNavigationLink(value: marketplaceDestination) {
                label
            }
            .help("plugin_marketplace")
            .disabled(presenter.state.busy)
        } else if let onOpenMarketplace {
            Button(action: onOpenMarketplace) {
                label
            }
            .help("plugin_marketplace")
            .disabled(presenter.state.busy)
        }
    }

    private var betaNotice: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(fontAwesome: .circleInfo)
                .foregroundStyle(.tint)
                .accessibilityHidden(true)
            Text("plugin_beta_description")
                .font(.subheadline)
                .flareSecondaryText()
                .frame(maxWidth: .infinity, alignment: .leading)
                // Feedback must bypass the app's social content routing.
                .environment(\.openURL, OpenURLAction { .systemAction($0) })
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder
    private func pluginRow(_ plugin: PluginManagementItemV1) -> some View {
        let name = plugin.nameText.text.isEmpty ? String(localized: "plugin_ai_untitled") : plugin.nameText.text
        let busy = presenter.state.busy || (plugin.authoring == nil && isDeveloping(plugin.pluginId))
        PluginInstalledRow(
            plugin: plugin,
            busy: busy,
            onUpdate: {
                Task { try? await facade.inspectGitHubUpdate(pluginId: plugin.pluginId) }
            },
            onCancelAuthoringUpdate: {
                Task { try? await facade.cancelPluginUpdate(pluginId: plugin.pluginId) }
            },
            onOpenExtension: {
                extensionPluginId = plugin.pluginId
            },
            onOpenSettings: {
                settingsPluginId = plugin.pluginId
            },
            onUninstall: {
                pendingUninstallId = plugin.pluginId
                pendingUninstallName = name
            },
            onToggleTimelineProcessor: { enabled in
                facade.setTimelineProcessorEnabled(pluginId: plugin.pluginId, enabled: enabled)
            }
        )
    }

    private func isDeveloping(_ pluginId: String) -> Bool {
        presenter.state.development.active && presenter.state.development.pluginId == pluginId
    }

    private var addMenu: some View {
        Menu {
            addActions
        } label: {
            Label {
                Text("plugin_add")
            } icon: {
                Image(fontAwesome: .plus)
            }
        }
        .labelStyle(.iconOnly)
        .accessibilityLabel(Text("plugin_add"))
        .help("plugin_add")
        .disabled(presenter.state.busy)
    }

    private var addActions: some View {
        Group {
            Button {
                gitHubURL = ""
                facade.openGitHubInstall()
            } label: {
                Label {
                    Text("plugin_install_github")
                } icon: {
                    Image(fontAwesome: .github)
                }
            }
            if agentEnabled {
                Button(action: onCreateWithAI) {
                    Label {
                        Text("plugin_ai_create")
                    } icon: {
                        Image(fontAwesome: .robot)
                    }
                }
            }
            Button {
                importsPlugin = true
            } label: {
                Label {
                    Text("plugin_install")
                } icon: {
                    Image(fontAwesome: .fileImport)
                }
            }
        }
    }

    private var maintenanceMenu: some View {
        Menu {
            #if os(macOS)
            Button("plugin_development") {
                facade.prepareDevelopment()
                showsDevelopment = true
            }
            #endif
            Button("plugin_check_updates") {
                Task { await checkUpdates() }
            }
            .disabled(isRefreshing || !presenter.state.plugins.contains { $0.sourceUrl != nil })
            if presenter.state.canRebuildIndex {
                rebuildIndexButton
            }
            Button("plugin_cleanup") {
                Task { try? await facade.cleanup() }
            }
            .disabled(presenter.state.canRebuildIndex)
        } label: {
            Label {
                Text("more")
            } icon: {
                Image(fontAwesome: .ellipsisVertical)
            }
        }
        .accessibilityLabel(Text("more"))
        .help("more")
        .disabled(presenter.state.busy)
    }

    private var rebuildIndexButton: some View {
        Button("plugin_rebuild_index") {
            Task { try? await facade.rebuildIndex() }
        }
        .disabled(presenter.state.busy)
    }

    #if os(macOS)
    private var developmentSection: some View {
        let state = presenter.state.development
        return Section("plugin_development") {
            Text("plugin_development_description").flareSecondaryText()
            if let directory = state.directory ?? state.recentDirectory {
                Text(directory).font(.caption).textSelection(.enabled)
            }
            if state.active {
                Text("\(state.pluginId ?? "") · #\(state.generation)")
            } else if let pluginId = state.pluginId {
                Text("\(state.name ?? pluginId) (\(pluginId))")
            }
            if state.validating {
                ProgressView("plugin_development_validating")
            } else if state.candidateHash != nil {
                Text(state.active && state.candidateHash == state.runningHash
                     ? "plugin_development_current" : "plugin_development_ready")
            }
            if let error = state.error {
                Text(error).font(.caption).foregroundStyle(.red).textSelection(.enabled)
            }
            HStack {
                Button("plugin_development_open", action: openDevelopmentDirectory)
                    .disabled(state.busy || state.active)
                Button(state.active ? "plugin_development_reload" : "plugin_development_start") {
                    Task { try? await facade.reloadDevelopment(confirmed: false) }
                }
                .disabled(state.busy || state.validating || state.candidateHash == nil)
                if state.directory != nil {
                    Button("plugin_development_stop") {
                        Task {
                            do {
                                try await facade.stopDevelopment()
                                PluginDevelopmentDirectoryAccess.release()
                            } catch { /* The shared state displays the failure. */ }
                        }
                    }
                    .disabled(state.busy)
                }
                if state.busy { ProgressView().controlSize(.small) }
            }
            if !state.messages.isEmpty {
                DisclosureGroup("plugin_development_diagnostics") {
                    Text(state.messages.joined(separator: "\n"))
                        .font(.caption.monospaced()).textSelection(.enabled)
                }
            }
        }
        .alert("plugin_development", isPresented: Binding(
            get: { presenter.state.development.reviewHash != nil },
            set: { _ in }
        )) {
            Button("Cancel", role: .cancel) { facade.cancelDevelopmentReview() }
            Button(state.active ? "plugin_development_reload" : "plugin_development_start") {
                Task { try? await facade.reloadDevelopment(confirmed: true) }
            }
            .keyboardShortcut(.defaultAction)
            .disabled(state.busy)
        } message: {
            Text(([String(localized: "plugin_development_review")]
                  + state.permissions.map { "• " + pluginPermissionText($0) }
                  + (state.credentialSchemaChanged ? [String(localized: "plugin_development_schema")] : []))
                .joined(separator: "\n"))
        }
    }

    private func openDevelopmentDirectory() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        if let recent = presenter.state.development.recentDirectory {
            panel.directoryURL = URL(fileURLWithPath: recent, isDirectory: true)
        }
        guard panel.runModal() == .OK, let url = panel.url else { return }
        PluginDevelopmentDirectoryAccess.retain(url)
        Task { try? await facade.openDevelopmentDirectory(path: url.path) }
    }
    #endif

    private var gitHubInstallSheet: some View {
        let busy = presenter.state.gitHubInstall?.busy == true
        return NBNavigationStack {
            Form {
                Section {
                    if let review = presenter.state.pendingInstall {
                        Text(installReviewText(review))
                    } else {
                        TextField(
                            "plugin_github_repository",
                            text: $gitHubURL,
                            prompt: Text(verbatim: "https://github.com/owner/repository")
                        )
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        #endif
                        .backportOnChange(of: gitHubURL) { _, _ in
                            facade.clearGitHubInstallError()
                        }
                    }
                } header: {
                    if let review = presenter.state.pendingInstall {
                        Text(verbatim: "\(review.name) \(review.version)")
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: 8) {
                        if presenter.state.pendingInstall == nil {
                            Text("plugin_github_path_hint")
                        }
                        if let error = presenter.state.gitHubInstall?.error {
                            Text(String(error.prefix(512))).foregroundStyle(.red)
                        }
                    }
                }
                if let review = presenter.state.pendingInstall {
                    PluginInstallReviewAutoAddSection(review: review, addDefaultTabs: $addDefaultTabs)
                }
            }
            #if os(macOS)
            .formStyle(.grouped)
            #endif
            .disabled(busy)
            .navigationTitle("plugin_install_github")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(role: .cancel) {
                        Task { try? await facade.cancelInstall() }
                    } label: {
                        Label {
                            Text("Cancel")
                        } icon: {
                            Image(fontAwesome: .xmark)
                        }
                    }
                    #if os(iOS)
                    .labelStyle(.iconOnly)
                    #else
                    .labelStyle(.titleOnly)
                    #endif
                    .disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        let isConfirming = presenter.state.pendingInstall != nil
                        Task {
                            do {
                                if isConfirming {
                                    try await facade.confirmInstall(addDefaultTabs: addDefaultTabs)
                                } else {
                                    try await facade.inspectGitHub(url: gitHubURL)
                                }
                            } catch { }
                        }
                    } label: {
                        Label {
                            Text("plugin_confirm_install")
                        } icon: {
                            Image(fontAwesome: .check)
                        }
                    }
                    #if os(iOS)
                    .labelStyle(.iconOnly)
                    #else
                    .labelStyle(.titleOnly)
                    #endif
                    .disabled(busy || (presenter.state.pendingInstall == nil && gitHubURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty))
                }
            }
            .overlay { if busy { ProgressView() } }
        }
        .interactiveDismissDisabled(busy || presenter.state.pendingInstall != nil)
        .backportOnChange(of: presenter.state.pendingInstall?.pluginId, initial: true) { _, _ in
            addDefaultTabs = true
        }
        .alert(
            "plugin_large_repository_title",
            isPresented: Binding(
                get: { presenter.state.needsRepositoryDownloadConfirmation },
                set: { _ in }
            )
        ) {
            Button("Cancel", role: .cancel) {
                Task { try? await facade.cancelRepositoryDownload() }
            }
            Button("plugin_continue_download") {
                Task { try? await facade.confirmRepositoryDownload() }
            }
        } message: {
            Text("plugin_large_repository_message")
        }
        #if os(macOS)
        .frame(minWidth: 440, minHeight: 280)
        #endif
    }

    private func importPlugin(_ result: Result<[URL], Error>) {
        switch result {
        case .failure:
            facade.reportOperationFailure()
        case .success(let urls):
            guard let url = urls.first else { return }
            Task { @MainActor in
                let accessed = url.startAccessingSecurityScopedResource()
                defer {
                    if accessed {
                        url.stopAccessingSecurityScopedResource()
                    }
                }
                _ = try? await facade.inspect(path: url.path)
            }
        }
    }

    private func issueText(_ code: String) -> String {
        let key: String
        switch code {
        case "index.corrupt":
            key = "plugin_issue_index_corrupt"
        case "package.missing-or-changed", "icon.missing-or-changed":
            key = "plugin_issue_files_missing"
        case "platform.conflict":
            key = "plugin_issue_platform_conflict"
        case "platform.invalid":
            key = "plugin_issue_platform_invalid"
        default:
            key = "plugin_operation_failed"
        }
        return String(localized: String.LocalizationValue(key))
    }

    private func runtimeIssueText(_ code: String) -> String {
        let key: String.LocalizationValue =
            code == "runtime.paused" ? "plugin_runtime_paused" : "plugin_runtime_fatal"
        return String(localized: key)
    }
}

public struct PluginMarketplaceView: View {
    #if os(macOS)
    @Environment(\.openSettings) private var openSettings
    @Environment(\.controlActiveState) private var controlActiveState
    #else
    @Environment(\.dismiss) private var dismiss
    #endif
    @StateObject private var presenter = KotlinPresenter(presenter: PluginMarketplacePresenter())
    @State private var marketplaceQuery = ""
    private let onSelectPluginSettings: (() -> Void)?

    public init(onSelectPluginSettings: (() -> Void)? = nil) {
        self.onSelectPluginSettings = onSelectPluginSettings
    }

    private var isItemsLoading: Bool {
        if case .loading = onEnum(of: presenter.state.items) { true } else { false }
    }

    private var isItemsSuccess: Bool {
        if case .success = onEnum(of: presenter.state.items) { true } else { false }
    }

    public var body: some View {
        marketplaceContent
            .searchable(text: $marketplaceQuery, prompt: Text("plugin_marketplace_search"))
            .backportOnChange(of: marketplaceQuery) { _, newValue in
                presenter.state.setQuery(query: newValue)
            }
            .refreshable { try? await presenter.state.refreshSuspend() }
            .overlay {
                if presenter.state.busy {
                    ProgressView()
                        .padding()
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
                }
            }
            #if os(macOS)
            .backportOnChange(of: controlActiveState) { _, state in
                if state == .key {
                    presenter.state.refreshIfStale()
                }
            }
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    marketplaceRefreshButton
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .padding(.horizontal, MacPluginLayout.pagePadding)
            .padding(.top, 6)
            #endif
            .navigationTitle(String(localized: "plugin_marketplace"))
            .modifier(PluginInstallPresentationModifier(
                pendingInstall: presenter.state.pendingInstall,
                needsRepositoryDownloadConfirmation: presenter.state.needsRepositoryDownloadConfirmation,
                busy: presenter.state.busy,
                suppressParentDialogs: false,
                onConfirmInstall: { addDefaultTabs in
                    try? await presenter.state.confirmInstall(addDefaultTabs: addDefaultTabs)
                },
                onCancelInstall: {
                    try? await presenter.state.cancelInstall()
                },
                onConfirmDownload: {
                    try? await presenter.state.confirmRepositoryDownload()
                },
                onCancelDownload: {
                    try? await presenter.state.cancelRepositoryDownload()
                }
            ))
    }

    @ViewBuilder
    private var marketplaceContent: some View {
        #if os(macOS)
        let state = presenter.state
        switch onEnum(of: state.items) {
        case .loading:
            VStack(spacing: 0) {
                if let error = state.error {
                    macPluginOperationNotice(error)
                        .padding(.horizontal, MacPluginLayout.nativeRowInset)
                }
                ProgressView("plugin_marketplace_loading")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        case .error(let error):
            VStack(spacing: 0) {
                if let operationError = state.error {
                    macPluginOperationNotice(operationError)
                        .padding(.horizontal, MacPluginLayout.nativeRowInset)
                }
                ContentUnavailableView {
                    Label("plugin_marketplace_failed", systemImage: "exclamationmark.triangle")
                } actions: {
                    Button("plugin_retry") { _ = error.onRetry() }
                        .buttonStyle(.borderedProminent)
                        .disabled(state.busy)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        case .empty:
            VStack(spacing: 0) {
                if let error = state.error {
                    macPluginOperationNotice(error)
                        .padding(.horizontal, MacPluginLayout.nativeRowInset)
                }
                Group {
                    let trimmedQuery = state.query.trimmingCharacters(in: .whitespacesAndNewlines)
                    if trimmedQuery.isEmpty {
                        ListEmptyView("plugin_marketplace_empty", icon: .puzzlePiece)
                    } else {
                        ContentUnavailableView.search(text: trimmedQuery)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        case .success:
            List { marketplaceSections }
        }
        #else
        List { marketplaceSections }
        #endif
    }

    @ViewBuilder
    private var marketplaceSections: some View {
        let state = presenter.state
        #if os(macOS)
        if showsMarketplaceCommunityNotice(query: state.query, hasPlugins: true) {
            Section {
                GroupBox {
                    PluginMarketplaceCommunityNoticeView().padding(4)
                }
                .flareTextBackground(.flareSystemGroupedBackground)
                .listRowBackground(Color.clear)
                .listRowInsets(MacPluginLayout.rowInsets)
                .listRowSeparator(.hidden)
            }
        }
        if let error = state.error {
            Section { macPluginOperationNotice(error) }
        }
        #else
        if showsMarketplaceCommunityNotice(query: state.query, hasPlugins: isItemsSuccess) {
            Section {
                PluginMarketplaceCommunityNoticeView()
            }
        }
        if let error = state.error {
            Section {
                Text("plugin_operation_failed").foregroundStyle(.red)
                Text(verbatim: String(error.prefix(512))).font(.caption).foregroundStyle(.red)
            }
        }
        #endif
        Section {
            marketplacePagingView
        }
    }

    private var marketplacePagingView: some View {
        let state = presenter.state
        let trimmedQuery = state.query.trimmingCharacters(in: .whitespacesAndNewlines)
        return PagingView(
            data: state.items,
            id: { $0.id },
            successContent: { entry in
                PluginMarketplaceRow(
                    entry: entry,
                    installed: state.isInstalled(pluginId: entry.id),
                    managed: state.isManaged(pluginId: entry.id),
                    canInstall: state.canInstall,
                    onInstall: {
                        Task { try? await presenter.state.inspectMarketplace(entry: entry) }
                    },
                    onManage: {
                        #if os(macOS)
                        onSelectPluginSettings?()
                        openSettings()
                        #else
                        dismiss()
                        #endif
                    },
                    onIcon: {
                        try? await presenter.state.icon(entry: entry)
                    }
                )
            },
            loadingContent: {
                UiListPlaceholder()
            },
            errorContent: { _, retry in
                VStack(spacing: 8) {
                    Text("plugin_marketplace_failed").foregroundStyle(.red)
                    Button("plugin_retry", action: retry)
                        .disabled(state.busy)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            },
            emptyContent: {
                if trimmedQuery.isEmpty {
                    ListEmptyView("plugin_marketplace_empty", icon: .puzzlePiece)
                } else {
                    ListEmptyView("search_empty_title", icon: .magnifyingGlass)
                }
            }
        )
    }

    #if os(macOS)
    private var marketplaceRefreshButton: some View {
        Button {
            presenter.state.refresh()
        } label: {
            Label {
                Text("plugin_marketplace_refresh")
            } icon: {
                Image(fontAwesome: .arrowsRotate)
            }
        }
        .labelStyle(.iconOnly)
        .help("plugin_marketplace_refresh")
        .disabled(presenter.state.isRefreshing || isItemsLoading || presenter.state.busy)
    }
    #endif
}

private struct PluginInstallPresentationModifier: ViewModifier {
    let pendingInstall: PluginInstallReviewV1?
    let needsRepositoryDownloadConfirmation: Bool
    let busy: Bool
    let suppressParentDialogs: Bool
    let onConfirmInstall: (Bool) async -> Void
    let onCancelInstall: () async -> Void
    let onConfirmDownload: () async -> Void
    let onCancelDownload: () async -> Void
    @State private var addDefaultTabs = true

    func body(content: Content) -> some View {
        content
            .alert(
                "plugin_large_repository_title",
                isPresented: Binding(
                    get: { needsRepositoryDownloadConfirmation && !suppressParentDialogs },
                    set: { _ in }
                )
            ) {
                Button("Cancel", role: .cancel) {
                    Task { await onCancelDownload() }
                }
                Button("plugin_continue_download") {
                    Task { await onConfirmDownload() }
                }
            } message: {
                Text("plugin_large_repository_message")
            }
            .backportOnChange(of: pendingInstall?.pluginId, initial: true) { _, _ in
                addDefaultTabs = true
            }
            .sheet(isPresented: Binding(
                get: { pendingInstall != nil && !suppressParentDialogs },
                set: { visible in
                    if !visible && pendingInstall != nil && !suppressParentDialogs {
                        Task { await onCancelInstall() }
                    }
                }
            )) {
                installReviewSheet
            }
    }

    private var installReviewSheet: some View {
        NBNavigationStack {
            Form {
                if let review = pendingInstall {
                    Section {
                        Text(installReviewText(review))
                    } header: {
                        Text(verbatim: "\(review.name) \(review.version)")
                    }
                    PluginInstallReviewAutoAddSection(review: review, addDefaultTabs: $addDefaultTabs)
                }
            }
            #if os(macOS)
            .formStyle(.grouped)
            #endif
            .disabled(busy)
            .navigationTitle(pendingInstall.map { "\($0.name) \($0.version)" } ?? String(localized: "plugin_confirm_install"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(role: .cancel) {
                        Task { await onCancelInstall() }
                    } label: {
                        Label {
                            Text("Cancel")
                        } icon: {
                            Image(fontAwesome: .xmark)
                        }
                    }
                    #if os(iOS)
                    .labelStyle(.iconOnly)
                    #else
                    .labelStyle(.titleOnly)
                    #endif
                    .disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        let addTabs = addDefaultTabs
                        Task { await onConfirmInstall(addTabs) }
                    } label: {
                        Label {
                            Text("plugin_confirm_install")
                        } icon: {
                            Image(fontAwesome: .check)
                        }
                    }
                    #if os(iOS)
                    .labelStyle(.iconOnly)
                    #else
                    .labelStyle(.titleOnly)
                    #endif
                    .keyboardShortcut(.defaultAction)
                    .disabled(busy)
                }
            }
            .overlay { if busy { ProgressView() } }
        }
        .interactiveDismissDisabled(busy)
        #if os(macOS)
        .frame(minWidth: 440, minHeight: 280)
        #endif
    }
}

private struct PluginInstallReviewAutoAddSection: View {
    let review: PluginInstallReviewV1
    @Binding var addDefaultTabs: Bool

    var body: some View {
        if review.canAutoAddDefaultTabs {
            Section {
                Toggle(isOn: $addDefaultTabs) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("plugin_install_auto_add_tabs")
                        Text(verbatim: review.defaultGuestTabTitles.joined(separator: ", "))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
    }
}

private func installReviewText(_ review: PluginInstallReviewV1) -> String {
    var lines = [review.sourceUrl == nil ? String(localized: "plugin_unverified_warning") : String(localized: "plugin_unverified_github_warning")]
    if let source = review.sourceUrl { lines.append(source) }
    if !review.capabilities.isEmpty {
        lines.append("")
        lines.append(String(localized: "plugin_capabilities"))
        lines.append(contentsOf: review.capabilities.map { "• \($0)" })
    }
    if !review.permissions.isEmpty {
        lines.append("")
        lines.append(String(localized: "plugin_permissions"))
        lines.append(contentsOf: review.permissions.map { "• " + pluginPermissionText($0) })
    }
    lines.append(contentsOf: review.warnings.compactMap(warningText))
    return lines.joined(separator: "\n")
}

private func warningText(_ warning: PluginInstallWarningV1) -> String? {
    let key: String
    switch warning.type {
    case .unverifiedLocal:
        return nil
    case .addedPermission:
        key = "plugin_warning_added_permission"
    case .downgrade:
        key = "plugin_warning_downgrade"
    case .sameVersionDifferentHash:
        key = "plugin_warning_changed_package"
    case .compatibility:
        key = "plugin_warning_compatibility"
    case .sourceChanged:
        key = "plugin_warning_source_changed"
    case .tagMoved:
        key = "plugin_warning_tag_moved"
    }
    let message = String(localized: String.LocalizationValue(key))
    let detail = warning.permission.map(pluginPermissionText) ?? warning.detail?.replacingOccurrences(
        of: "$accountOrigin",
        with: String(localized: "plugin_permission_account_origin_label")
    )
    return "• " + (detail.map { "\(message): \($0)" } ?? message)
}

#if os(macOS)
// The directory watcher outlives this view; retain access until development stops.
@MainActor
private enum PluginDevelopmentDirectoryAccess {
    private static var url: URL?
    static func retain(_ selected: URL) {
        release()
        if selected.startAccessingSecurityScopedResource() { url = selected }
    }
    static func release() {
        url?.stopAccessingSecurityScopedResource()
        url = nil
    }
}
#endif

func pluginAuthoringLabel(_ phase: PluginAuthoringPhase) -> LocalizedStringKey {
    switch phase {
    case .validating: return "plugin_ai_validating"
    case .waitingForOperations: return "plugin_ai_waiting"
    case .applied: return "plugin_ai_applied"
    case .failed: return "plugin_ai_failed"
    default: return "plugin_ai_idle"
    }
}

func pluginPermissionText(_ permission: PluginPermission) -> String {
    if permission.type == .mediaNetwork {
        return String(localized: "plugin_permission_media_network")
    }
    if permission.type == .timelinePostAccess {
        return String(
            localized: "plugin_permission_timeline_post_access",
            defaultValue: "Read displayed timeline posts to attach widgets, which may send post content to permitted network origins"
        )
    }
    if permission.type == .accountHttpOrigin {
        let origin = permission.origin == "$accountOrigin"
            ? String(localized: "plugin_permission_account_origin_label") : permission.origin
        return String(format: String(localized: "plugin_permission_account_http_origin"), permission.platformId ?? "", origin)
    }
    if permission.type == .httpOrigin {
        return String(format: String(localized: "plugin_permission_http_origin"), permission.origin)
    }
    let accountToken = "$accountOrigin"
    let accountRelativePath =
        permission.origin == accountToken || permission.origin.hasPrefix(accountToken + "/")
            ? String(permission.origin.dropFirst(accountToken.count))
            : nil
    let origin = accountRelativePath.map {
        String(localized: "plugin_permission_account_origin_label") + $0
    } ?? permission.origin
    guard let cookieName = permission.cookieName else {
        return accountRelativePath == nil
            ? String(format: String(localized: "plugin_permission_auth_origin"), origin)
            : String(localized: "plugin_permission_account_origin")
    }
    return String(
        format: String(localized: "plugin_permission_cookie"),
        origin,
        cookieName
    )
}

@ViewBuilder
private func pluginIcon(path: String) -> some View {
    #if os(iOS)
    if let image = UIImage(contentsOfFile: path) {
        Image(uiImage: image)
            .resizable()
            .scaledToFit()
    } else {
        Image(fontAwesome: .puzzlePiece)
    }
    #elseif os(macOS)
    if let image = NSImage(contentsOfFile: path) {
        Image(nsImage: image)
            .resizable()
            .scaledToFit()
    } else {
        Image(fontAwesome: .puzzlePiece)
    }
    #else
    Image(fontAwesome: .puzzlePiece)
    #endif
}

private func pluginRowMoreLabel() -> some View {
    Label {
        Text("more")
    } icon: {
        Image(fontAwesome: .ellipsisVertical)
            #if os(macOS)
            .frame(width: 28, height: 28)
            .contentShape(Rectangle())
            #else
            .frame(minWidth: 44, minHeight: 44)
            #endif
    }
}

#if os(macOS)
private enum MacPluginLayout {
    static let pagePadding: CGFloat = 16
    // Plain lists inset their row content inside the scroll view.
    static let nativeRowInset: CGFloat = 8
    static let rowInsets = EdgeInsets(top: 10, leading: 0, bottom: 10, trailing: 0)
}

private extension View {
    func macPluginStateRow() -> some View {
        frame(maxWidth: .infinity)
            .padding(.vertical, 24)
            .listRowInsets(MacPluginLayout.rowInsets)
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
    }
}

private func macPluginOperationNotice(_ error: String) -> some View {
    macPluginNotice("plugin_operation_failed_title", detail: Text(verbatim: String(error.prefix(512)))) {}
}

private func macPluginNotice<Actions: View>(
    _ title: LocalizedStringKey,
    detail: Text,
    @ViewBuilder actions: () -> Actions
) -> some View {
    GroupBox {
        HStack(spacing: 12) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(.orange)
                .frame(width: 20)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline)
                detail
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            actions()
                .buttonStyle(.bordered)
                .controlSize(.small)
                .fixedSize(horizontal: true, vertical: false)
        }
        .padding(4)
    }
    .listRowInsets(MacPluginLayout.rowInsets)
    .listRowBackground(Color.clear)
    .listRowSeparator(.hidden)
}

#endif

func pluginListRow<Details: View, Actions: View>(
    name: String,
    iconPath: String,
    @ViewBuilder details: () -> Details,
    @ViewBuilder actions: () -> Actions
) -> some View {
    HStack(spacing: 8) {
        pluginIcon(path: iconPath)
            .font(.title3)
            .frame(width: 44, height: 44)
            .background(.quaternary)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            .accessibilityHidden(true)
            .frame(maxHeight: .infinity, alignment: .top)
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: name).font(.headline)
            details()
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        HStack(spacing: 4) { actions() }
            #if os(macOS)
            .controlSize(.small)
            #endif
            .fixedSize(horizontal: false, vertical: true)
    }
    .fixedSize(horizontal: false, vertical: true)
    .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] + 52 }
    #if os(macOS)
    .alignmentGuide(.listRowSeparatorTrailing) { $0[.trailing] }
    .listRowInsets(MacPluginLayout.rowInsets)
    #else
    .padding(.vertical, 4)
    #endif
}

func pluginRowButton(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
    Button(action: action) {
        Text(title)
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            #if os(iOS)
            .frame(minWidth: 32, minHeight: 32)
            #endif
    }
}

@ViewBuilder
private func pluginRepositoryLink(name: String, address: String?) -> some View {
    if let address, let url = URL(string: address), url.scheme == "https" {
        Link(destination: url) {
            Text(verbatim: name)
                .underline()
                .foregroundStyle(.tint)
                .multilineTextAlignment(.leading)
        }
        .font(.subheadline)
        .buttonStyle(.plain)
        .environment(\.openURL, OpenURLAction { .systemAction($0) })
    } else {
        Text(verbatim: name).font(.subheadline).foregroundStyle(.secondary)
    }
}

struct PluginReleaseMetadata: View {
    @Environment(\.locale) private var locale
    let version: String?
    let updatedAt: String?

    var body: some View {
        let versionLabel = version.flatMap { $0.isEmpty ? nil : "v\($0)" }
        let dateLabel = Self.formattedDay(updatedAt, locale: locale).map { Text("plugin_updated_at \($0)") }
        Group {
            if let versionLabel, let dateLabel {
                if #available(iOS 16.0, macOS 13.0, *) {
                    ViewThatFits(in: .horizontal) {
                        Text("\(Text(verbatim: versionLabel)) · \(dateLabel)")
                            .fixedSize()
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: versionLabel)
                            dateLabel
                        }
                        .accessibilityElement(children: .combine)
                    }
                } else {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: versionLabel)
                        dateLabel
                    }
                    .accessibilityElement(children: .combine)
                }
            } else if let versionLabel {
                Text(verbatim: versionLabel)
            } else if let dateLabel {
                dateLabel
            }
        }
        .font(.caption)
        .monospacedDigit()
        .foregroundStyle(.secondary)
    }

    static func formattedDay(_ value: String?, locale: Foundation.Locale) -> String? {
        let isoDay = Date.ISO8601FormatStyle().year().month().day()
        guard let value, let date = try? isoDay.parse(value), isoDay.format(date) == value else { return nil }
        return date.formatted(Date.FormatStyle(date: .abbreviated, time: .omitted, locale: locale, timeZone: .gmt))
    }
}

struct PluginMarketplaceCommunityNoticeView: View {
    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(fontAwesome: .circleInfo)
                .foregroundStyle(.tint)
                .accessibilityHidden(true)
            Text("plugin_marketplace_community_notice")
                .font(.subheadline)
                .flareSecondaryText()
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 4)
    }
}

private func isUsableLocaleIdentifier(_ id: String) -> Bool {
    let base = id
        .split(separator: "@", maxSplits: 1, omittingEmptySubsequences: false)[0]
        .split(separator: ".", maxSplits: 1, omittingEmptySubsequences: false)[0]
        .trimmingCharacters(in: .whitespacesAndNewlines)
    guard !base.isEmpty else { return false }
    let normalized = base.lowercased()
    return normalized != "c" && !normalized.hasPrefix("posix")
}

internal func marketplaceLocaleIdentifier(
    environmentIdentifier: String,
    preferredLanguages: [String] = Foundation.Locale.preferredLanguages
) -> String {
    if isUsableLocaleIdentifier(environmentIdentifier) {
        return environmentIdentifier
    }
    return preferredLanguages.first(where: isUsableLocaleIdentifier) ?? "en"
}

struct PluginMarketplaceRow: View {
    @Environment(\.locale) private var locale
    let entry: PluginMarketplaceEntryV1
    let installed: Bool
    let managed: Bool
    let canInstall: Bool
    let onInstall: () -> Void
    let onManage: () -> Void
    var onIcon: () async -> String? = { nil }
    @State private var iconPath: String?

    internal static func repositoryMenuAccessibilityLabel(
        for displayName: String
    ) -> String {
        "\(String(localized: "more")): \(displayName)"
    }

    internal static func repositoryMenuAccessibilityLabel(
        for entry: PluginMarketplaceEntryV1,
        localeIdentifier: String
    ) -> String {
        let resolvedLocale = marketplaceLocaleIdentifier(environmentIdentifier: localeIdentifier)
        return repositoryMenuAccessibilityLabel(for: entry.localizedName(locale: resolvedLocale))
    }

    var body: some View {
        let localeIdentifier = marketplaceLocaleIdentifier(environmentIdentifier: locale.identifier)
        let displayName = entry.localizedName(locale: localeIdentifier)
        let displayDescription = entry.localizedDescription(locale: localeIdentifier)
        pluginListRow(name: displayName, iconPath: iconPath ?? "") {
            pluginRepositoryLink(name: entry.repositoryFullName, address: entry.repositoryWebUrl)
            if !displayDescription.isEmpty {
                Text(verbatim: displayDescription)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            PluginReleaseMetadata(version: entry.version, updatedAt: entry.updatedAt)
            if managed && !installed {
                Text("plugin_marketplace_local")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        } actions: {
            if managed {
                pluginRowButton("plugin_marketplace_manage", action: onManage)
                    .buttonStyle(.bordered)
            } else {
                pluginRowButton("plugin_marketplace_install", action: onInstall)
                    .buttonStyle(.borderedProminent)
                    .disabled(!canInstall)
            }
            repositoryMenu(displayName: displayName)
        }
        .task(id: entry.icon) {
            iconPath = await onIcon()
        }
    }

    private func repositoryMenu(displayName: String) -> some View {
        Menu {
            if let url = URL(string: entry.repositoryWebUrl), url.scheme == "https" {
                Link("plugin_marketplace_repository", destination: url)
                    .environment(\.openURL, OpenURLAction { .systemAction($0) })
            }
        } label: {
            pluginRowMoreLabel()
        }
        .labelStyle(.iconOnly)
        .buttonStyle(.borderless)
        .accessibilityLabel(Text(verbatim: Self.repositoryMenuAccessibilityLabel(for: displayName)))
        #if os(macOS)
        .menuIndicator(.hidden)
        #endif
    }
}

struct PluginInstalledRow: View {
    let plugin: PluginManagementItemV1
    let busy: Bool
    let onUpdate: () -> Void
    let onCancelAuthoringUpdate: () -> Void
    let onOpenExtension: () -> Void
    let onOpenSettings: () -> Void
    let onUninstall: () -> Void
    let onToggleTimelineProcessor: (Bool) -> Void

    private var displayName: String {
        plugin.nameText.text.isEmpty ? String(localized: "plugin_ai_untitled") : plugin.nameText.text
    }

    var body: some View {
        pluginListRow(name: displayName, iconPath: plugin.iconPath) {
            if let source = plugin.repositoryFullName ?? plugin.sourceUrl {
                pluginRepositoryLink(name: source, address: plugin.repositoryWebUrl)
            } else if plugin.authoring == nil {
                Text("plugin_local_import").font(.caption).foregroundStyle(.secondary)
            }
            PluginReleaseMetadata(version: plugin.version, updatedAt: plugin.updatedAt)
            if let authoring = plugin.authoring {
                Text(String(format: String(localized: "plugin_ai_source_revision"), authoring.revision))
                    .font(.caption).foregroundStyle(.secondary)
                if authoring.phase != .idle && authoring.phase != .applied {
                    Text(pluginAuthoringLabel(authoring.phase)).font(.caption).flareSecondaryText()
                }
                if let error = authoring.error {
                    Text(verbatim: error).font(.caption).foregroundStyle(.red)
                }
            }
            if plugin.hasTimelineProcessor {
                let toggleLabel = String(
                    localized: "plugin_timeline_processor_toggle",
                    defaultValue: "Timeline post widgets"
                )
                let toggleBinding = Binding<Bool>(
                    get: { plugin.timelineProcessorEnabled },
                    set: { enabled in onToggleTimelineProcessor(enabled) }
                )
                #if os(macOS)
                Toggle(isOn: toggleBinding) {
                    Text(verbatim: toggleLabel)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .toggleStyle(.switch)
                .controlSize(.small)
                .disabled(busy)
                .padding(.top, 4)
                #else
                Toggle(isOn: toggleBinding) {
                    Text(verbatim: toggleLabel)
                        .font(.subheadline)
                }
                .toggleStyle(.switch)
                .disabled(busy)
                .padding(.top, 4)
                #endif
            }
        } actions: {
            if plugin.availableUpdate != nil {
                pluginRowButton("plugin_update", action: onUpdate)
                    .buttonStyle(.borderedProminent)
                    .disabled(busy)
            }
            if plugin.authoring?.canCancelUpdate == true {
                pluginRowButton("plugin_ai_stop", action: onCancelAuthoringUpdate)
                    .buttonStyle(.bordered)
                    .disabled(busy)
            }
            pluginMenu
                .disabled(busy)
        }
    }

    private var pluginMenu: some View {
        Menu {
            if let source = plugin.repositoryWebUrl, let url = URL(string: source) {
                Link("plugin_marketplace_repository", destination: url)
                    .environment(\.openURL, OpenURLAction { .systemAction($0) })
            } else {
                Text(verbatim: plugin.pluginId)
            }
            if plugin.hasPlatformExtension {
                Button("plugin_extension_title", action: onOpenExtension)
            }
            if plugin.hasSettings {
                Button("settings_title", action: onOpenSettings)
            }
            Button(role: .destructive, action: onUninstall) {
                Label {
                    Text("plugin_uninstall")
                } icon: {
                    Image(fontAwesome: .trash)
                }
            }
        } label: {
            pluginRowMoreLabel()
        }
        .labelStyle(.iconOnly)
        .buttonStyle(.borderless)
        .accessibilityLabel(Text(verbatim: "\(String(localized: "more")): \(displayName)"))
        .help("more")
        #if os(macOS)
        .menuIndicator(.hidden)
        #endif
    }
}

func showsMarketplaceCommunityNotice(query: String, hasPlugins: Bool) -> Bool {
    query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && hasPlugins
}
