import FlareAppleCore
import KotlinSharedUI
import SwiftUI
import UniformTypeIdentifiers

public struct EditRssSheet: View {
    @Environment(\.dismiss) private var dismiss

    private let id: Int?
    private let showPinToHomeTabs: Bool
    private let onImportOPML: (URL) -> Void

    private let publicRssHubServer = [
        "https://rsshub.rssforever.com",
        "https://hub.slarker.me",
        "https://rsshub.pseudoyu.com"
    ]

    @StateObject private var presenter: KotlinPresenter<EditRssSourcePresenterState>
    @StateObject private var tabPresenter = KotlinPresenter(presenter: RssListWithTabsPresenter())
    @State private var url: String
    @State private var title: String = ""
    @State private var rssHubHost: String = ""
    @State private var selectedRssSources: [UiRssSource] = []
    @State private var selectedMastodonTypes: [SubscriptionType] = []
    @State private var pinnedInTabsOverride: Bool? = nil
    @State private var originalSource: UiRssSource? = nil
    @State private var hasLoadedInitialTitle = false
    @State private var showFileImporter = false

    public init(
        id: Int?,
        initialUrl: String? = nil,
        initialDisplayMode: RssDisplayMode? = nil,
        showPinToHomeTabs: Bool = true,
        onImportOPML: @escaping (URL) -> Void
    ) {
        self.id = id
        self.showPinToHomeTabs = showPinToHomeTabs
        self.onImportOPML = onImportOPML
        let kotlinId = id.map { KotlinInt(value: Int32($0)) }
        _presenter = StateObject(wrappedValue: KotlinPresenter(presenter: EditRssSourcePresenter(id: kotlinId, initialDisplayMode: initialDisplayMode)))
        self.url = initialUrl ?? ""
    }

    public var body: some View {
        Form {
            formContent
        }
        .rssFormStyle()
        .backportOnChange(of: presenter.state.checkState) { _, newValue in
            handleCheckStateChange(newValue)
        }
        .backportOnChange(of: presenter.state.inputState) { _, newValue in
            handleInputStateChange(newValue)
        }
        .backportOnChange(of: presenter.state.data, initial: true) { _, newValue in
            if case .success(let success) = onEnum(of: newValue) {
                if id != nil, originalSource == nil {
                    originalSource = success.data
                }
                if !hasLoadedInitialTitle {
                    title = success.data.title ?? ""
                    hasLoadedInitialTitle = true
                }
            }
        }
        .navigationTitle(id == nil ? "add_rss_title" : "edit_rss_title")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(role: .cancel) {
                    dismiss()
                } label: {
                    Label {
                        Text("Cancel")
                    } icon: {
                        Image(fontAwesome: .xmark)
                    }
                }
            }

            ToolbarItem(placement: .confirmationAction) {
                Button {
                    save()
                    dismiss()
                } label: {
                    Label {
                        Text("ok_button")
                    } icon: {
                        Image(fontAwesome: .check)
                    }
                }
                .disabled(saveDisabled)
            }
        }
        .onAppear {
            if !url.isEmpty {
                presenter.state.checkUrl(value: url)
            }
        }
    }

    @ViewBuilder
    private var formContent: some View {
        Section {
            HStack(spacing: 10) {
                TextField("rss_url_placeholder", text: $url)
                    .rssURLTextFieldStyle()
                    .onSubmit {
                        presenter.state.checkUrl(value: url)
                    }
                    .backportOnChange(of: url) { _, newValue in
                        presenter.state.checkUrl(value: newValue)
                    }

                RssCheckStateIndicator(state: presenter.state.checkState)
            }
        } header: {
            Text("rss_url_header")
        } footer: {
            VStack(alignment: .leading, spacing: 8) {
                Text("subscription_url_hint")
                if url.isEmpty && id == nil {
                    Button("opml_import") {
                        showFileImporter = true
                    }
                    .fileImporter(
                        isPresented: $showFileImporter,
                        allowedContentTypes: [.opml, .plainText, .xml, .text]
                    ) { result in
                        switch result {
                        case .success(let url):
                            onImportOPML(url)
                            dismiss()
                        case .failure(let error):
                            print(error)
                        }
                    }
                }
            }
        }

        StateView(state: presenter.state.checkState) { state in
            switch onEnum(of: state) {
            case .rssFeed(let rssFeed):
                Section {
                    HStack(spacing: 10) {
                        if let favIcon = rssFeed.icon, !favIcon.isEmpty {
                            NetworkImage(data: UiMediaImage(url: favIcon, proxy: ProxyRef.Global.shared))
                                .frame(width: 24, height: 24)
                                .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                        } else {
                            Image(fontAwesome: .squareRss)
                        }
                        TextField("rss_item_title", text: $title)
                            .rssPlainTextFieldStyle()
                    }

                    Text(rssFeed.url)
                        .font(.caption)
                        .flareSecondaryText()
                        .textSelection(.enabled)
                } header: {
                    Text("rss_feed_header")
                }

            case .rssSources(let rssSources):
                Section {
                    ForEach(rssSources.sources, id: \.url) { item in
                        SelectableRssSourceRow(
                            item: item,
                            isSelected: selectedRssSources.contains(where: { $0.url == item.url })
                        )
                        .onTapGesture {
                            toggleRssSource(item)
                        }
                        if selectedRssSources.contains(where: { $0.url == item.url }),
                           let mode = presenter.state.readingModes.first(where: { $0.url == item.url }) {
                            RssReadingModePicker(mode: mode) {
                                presenter.state.setSourceDisplayMode(url: item.url, value: $0)
                            }
                        }
                    }
                } header: {
                    Text("rss_sources_header")
                }

            case .rssHub:
                Section {
                    TextField("rss_item_title", text: $title)
                        .rssPlainTextFieldStyle()

                    HStack(spacing: 10) {
                        TextField("rss_hub_host_placeholder", text: $rssHubHost)
                            .rssURLTextFieldStyle()
                            .onSubmit {
                                presenter.state.checkRssHubServer(value: rssHubHost)
                            }
                            .backportOnChange(of: rssHubHost) { _, newValue in
                                presenter.state.checkRssHubServer(value: newValue)
                            }

                        if let rssHubCheckState = presenter.state.rssHubCheckState {
                            RssCheckStateIndicator(state: rssHubCheckState)
                        }
                    }

                    if !presenter.state.actualRssHubUrl.isEmpty {
                        Text(presenter.state.actualRssHubUrl)
                            .font(.caption)
                            .flareSecondaryText()
                            .textSelection(.enabled)
                    }
                } header: {
                    Text("rss_hub_header")
                }

                Section {
                    ForEach(publicRssHubServer, id: \.self) { server in
                        Button(server) {
                            rssHubHost = server
                        }
                        .buttonStyle(.plain)
                    }
                } header: {
                    Text("rss_hub_server_header")
                }

            case .subscriptionInstance(let subscriptionInstance):
                Section {
                    ForEach(subscriptionInstance.availableTimelines, id: \.self) { type in
                        SelectableSubscriptionTypeRow(
                            icon: subscriptionInstance.icon,
                            title: labelForSubscriptionType(type),
                            isSelected: selectedMastodonTypes.contains(type)
                        )
                        .onTapGesture {
                            toggleSubscriptionType(type)
                        }
                    }
                } header: {
                    Text("mastodon_available_timelines")
                }
            }

            if case .rssSources = onEnum(of: state) {
                EmptyView()
            } else if case .subscriptionInstance = onEnum(of: state) {
                EmptyView()
            } else if let mode = presenter.state.readingModes.first {
                Section {
                    RssReadingModePicker(mode: mode) { presenter.state.setDisplayMode(value: $0) }
                }
            }

            if showPinToHomeTabs {
                Section {
                    Toggle(isOn: Binding(get: {
                        resolvedPinnedInTabs
                    }, set: { value in
                        pinnedInTabsOverride = value
                    })) {
                        Text("rss_sources_pinned_in_tabs", bundle: FlareAppleUILocalization.bundle)
                    }
                    .accessibilityIdentifier("rss-pin-to-home-tabs-toggle")
                }
            }
        }
    }

    private var loadedOriginalSource: UiRssSource? {
        guard id != nil else {
            return nil
        }
        if let originalSource {
            return originalSource
        }
        if case .success(let dataSuccess) = onEnum(of: presenter.state.data) {
            return dataSuccess.data
        }
        return nil
    }

    private var currentPinnedInTabs: Bool? {
        guard showPinToHomeTabs,
              let source = loadedOriginalSource,
              case .success(let pinsSuccess) = onEnum(of: tabPresenter.state.pins)
        else {
            return nil
        }
        return pinsSuccess.data.contains(item: source)
    }

    private var resolvedPinnedInTabs: Bool {
        pinnedInTabsOverride ?? currentPinnedInTabs ?? false
    }

    private func handleCheckStateChange(_ newValue: UiState<CheckRssSourcePresenterStateRssState>) {
        selectedRssSources = []
        presenter.state.clearSelectedSources()
        selectedMastodonTypes = []
        rssHubHost = ""
        if case .success(let success) = onEnum(of: newValue),
           case .rssFeed(let feed) = onEnum(of: success.data),
           title.isEmpty {
            title = feed.title
        }
    }

    private func handleInputStateChange(_ newValue: UiState<EditRssSourcePresenterStateRssInputState>) {
        if case .success(let success) = onEnum(of: newValue),
           case .rssHub(let rssHubState) = onEnum(of: success.data),
           case .success(let checkSuccess) = onEnum(of: rssHubState.checkState),
           case .rssFeed(let feed) = onEnum(of: checkSuccess.data),
           title.isEmpty {
            title = feed.title
        }
    }

    private var saveDisabled: Bool {
        guard presenter.state.canSave else {
            return true
        }

        if case .success(let success) = onEnum(of: presenter.state.checkState) {
            switch onEnum(of: success.data) {
            case .rssSources:
                return selectedRssSources.isEmpty
            case .subscriptionInstance:
                return selectedMastodonTypes.isEmpty
            case .rssFeed, .rssHub:
                return false
            }
        }

        return true
    }

    private func toggleRssSource(_ item: UiRssSource) {
        if let index = selectedRssSources.firstIndex(where: { $0.url == item.url }) {
            selectedRssSources.remove(at: index)
        } else {
            selectedRssSources.append(item)
        }
        presenter.state.selectSource(url: item.url, selected: selectedRssSources.contains { $0.url == item.url })
    }

    private func toggleSubscriptionType(_ type: SubscriptionType) {
        if let index = selectedMastodonTypes.firstIndex(of: type) {
            selectedMastodonTypes.remove(at: index)
        } else {
            selectedMastodonTypes.append(type)
        }
    }

    private func resolvedTitle(fallback: String) -> String {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? fallback : trimmed
    }

    private func save() {
        guard case .success(let success) = onEnum(of: presenter.state.inputState) else {
            return
        }

        let originalSourceSnapshot = loadedOriginalSource
        let currentPinnedSnapshot = currentPinnedInTabs
        let savedSources: [UiRssSource]
        switch onEnum(of: success.data) {
        case .rssFeed(let feed):
            let fallback: String = if case .success(let checkSuccess) = onEnum(of: presenter.state.checkState),
                                      case .rssFeed(let checkedFeed) = onEnum(of: checkSuccess.data),
                                      !checkedFeed.title.isEmpty {
                checkedFeed.title
            } else {
                url
            }
            savedSources = [feed.save(title: resolvedTitle(fallback: fallback), displayMode: presenter.state.displayMode)]
        case .rssHub(let rssHub):
            let fallback: String = if case .success(let checkSuccess) = onEnum(of: rssHub.checkState),
                                      case .rssFeed(let checkedFeed) = onEnum(of: checkSuccess.data),
                                      !checkedFeed.title.isEmpty {
                checkedFeed.title
            } else {
                rssHub.actualUrl
            }
            savedSources = [rssHub.save(title: resolvedTitle(fallback: fallback), displayMode: presenter.state.displayMode)]
        case .rssSources(let rssSources):
            rssSources.save(sources: selectedRssSources)
            savedSources = selectedRssSources
        case .subscriptionInstance(let subscriptionInstance):
            let typeNames: [SubscriptionType: String] = [
                SubscriptionType.mastodonTrends: String(localized: "mastodon_trending_statuses", bundle: .main),
                SubscriptionType.mastodonPublic: String(localized: "mastodon_federated_timeline", bundle: .main),
                SubscriptionType.mastodonLocal: String(localized: "mastodon_local_timeline", bundle: .main)
            ]
            savedSources = subscriptionInstance.save(selectedTypes: selectedMastodonTypes, typeNames: typeNames)
        }

        if let plan = RssPinReconciliation.plan(
            isEditing: id != nil,
            showPinToHomeTabs: showPinToHomeTabs,
            pinnedInTabsOverride: pinnedInTabsOverride,
            currentPinnedInTabs: currentPinnedSnapshot,
            originalSource: originalSourceSnapshot,
            savedSources: savedSources
        ) {
            tabPresenter.state.updatePins(pin: plan.pin, unpin: plan.unpin)
        }
    }
}

public enum RssPinReconciliation {
    public struct Plan {
        public let pin: [UiRssSource]
        public let unpin: [UiRssSource]
    }

    public static func plan(
        isEditing: Bool,
        showPinToHomeTabs: Bool,
        pinnedInTabsOverride: Bool?,
        currentPinnedInTabs: Bool?,
        originalSource: UiRssSource?,
        savedSources: [UiRssSource]
    ) -> Plan? {
        guard showPinToHomeTabs else {
            return nil
        }

        if !isEditing {
            let shouldPin = pinnedInTabsOverride ?? false
            return shouldPin ? Plan(pin: savedSources, unpin: []) : nil
        }

        guard let effectivePin = pinnedInTabsOverride ?? currentPinnedInTabs else {
            return nil
        }

        let original = originalSource.map { [$0] } ?? []
        if effectivePin {
            return Plan(pin: savedSources, unpin: original)
        } else {
            return Plan(pin: [], unpin: original + savedSources)
        }
    }
}

private struct RssCheckStateIndicator: View {
    let state: UiState<CheckRssSourcePresenterStateRssState>

    var body: some View {
        StateView(state: state) { state in
            switch onEnum(of: state) {
            case .rssFeed, .subscriptionInstance:
                Image(fontAwesome: .circleCheck)
                    .foregroundStyle(.green)
                    .accessibilityLabel(Text("rss_source_valid", bundle: FlareAppleUILocalization.bundle))
            case .rssHub, .rssSources:
                Image(fontAwesome: .circleChevronDown)
                    .flareSecondaryText()
                    .accessibilityLabel(Text("rss_source_options_available", bundle: FlareAppleUILocalization.bundle))
            }
        } errorContent: { _ in
            Image(fontAwesome: .circleExclamation)
                .foregroundStyle(.red)
                .accessibilityLabel(Text("rss_source_invalid", bundle: FlareAppleUILocalization.bundle))
        } loadingContent: {
            ProgressView()
                .controlSize(.small)
                .accessibilityLabel(Text("rss_source_checking", bundle: FlareAppleUILocalization.bundle))
        }
        .frame(width: 24)
    }
}

private struct SelectableRssSourceRow: View {
    let item: UiRssSource
    let isSelected: Bool

    var body: some View {
        HStack(spacing: 12) {
            UiRssView(data: item)
                .frame(maxWidth: .infinity, alignment: .leading)

            Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(.blue)
                .imageScale(.large)
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
        .accessibilityValue(Text(verbatim: selectionDescription(isSelected)))
    }
}

private struct SelectableSubscriptionTypeRow: View {
    let icon: String?
    let title: String
    let isSelected: Bool

    var body: some View {
        HStack(spacing: 12) {
            if let icon, !icon.isEmpty {
                NetworkImage(data: UiMediaImage(url: icon, proxy: ProxyRef.Global.shared))
                    .frame(width: 24, height: 24)
                    .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
            } else {
                Image(fontAwesome: .squareRss)
            }

            Text(title)
                .frame(maxWidth: .infinity, alignment: .leading)

            Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(.blue)
                .imageScale(.large)
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
        .accessibilityValue(Text(verbatim: selectionDescription(isSelected)))
    }
}

private func selectionDescription(_ isSelected: Bool) -> String {
    isSelected
        ? FlareAppleUILocalization.string("selected", fallback: "Selected")
        : FlareAppleUILocalization.string("not_selected", fallback: "Not selected")
}

private func labelForSubscriptionType(_ type: SubscriptionType) -> String {
    if type == SubscriptionType.mastodonTrends {
        return String(localized: "mastodon_trending_statuses", bundle: .main)
    } else if type == SubscriptionType.mastodonPublic {
        return String(localized: "mastodon_federated_timeline", bundle: .main)
    } else if type == SubscriptionType.mastodonLocal {
        return String(localized: "mastodon_local_timeline", bundle: .main)
    } else {
        return type.name
    }
}

private extension View {
    @ViewBuilder
    func rssURLTextFieldStyle() -> some View {
        #if os(iOS)
            self
                .textContentType(.URL)
                .keyboardType(.URL)
        #else
            self.textFieldStyle(.roundedBorder)
        #endif
    }

    @ViewBuilder
    func rssPlainTextFieldStyle() -> some View {
        #if os(macOS)
            self.textFieldStyle(.roundedBorder)
        #else
            self
        #endif
    }

    @ViewBuilder
    func rssFormStyle() -> some View {
        #if os(macOS)
            self.groupedFormCompat()
        #else
            self
        #endif
    }
}

private struct RssReadingModePicker: View {
    let mode: RssReadingMode
    let onSelect: (RssDisplayMode) -> Void

    var body: some View {
        Picker("rss_open_in", selection: Binding(get: { mode.displayMode }, set: onSelect)) {
            Text("rss_sources_full_content").tag(RssDisplayMode.fullContent)
            Text("rss_sources_description_only").tag(RssDisplayMode.descriptionOnly)
            Text("deep_link_account_picker_open_in_browser").tag(RssDisplayMode.openInBrowser)
        }
        if mode.automatic {
            Text(LocalizedStringKey(mode.checking ? "rss_open_mode_checking" : (mode.recommended != nil ? "rss_open_mode_recommended" : "rss_open_mode_unknown")))
                .font(.caption)
                .flareSecondaryText()
        }
    }
}
