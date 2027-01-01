import SwiftUI
import FlareAppleUI
import KotlinSharedUI
import FlareAppleCore
import NavigationBackport
struct TabSettingsScreen: View {
    @StateObject private var presenter = KotlinPresenter(presenter: HomeTabSettingsPresenter())
    @Environment(\.dismiss) private var dismiss
    @State private var tabItems: [UiTimelineTabItem] = []
    @State private var loadedTabs = false
    @State private var showAddTabSheet = false
    @State private var editItem: UiTimelineTabItem? = nil
    @State private var editGroup: UiGroupTimelineTabItem? = nil
    @State private var showCreateGroup = false

    private var enableMixedTimeline: Bool {
        TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabItems)
    }

    private var canShowMixedTimelineSetting: Bool {
        TabSettingsTabsReducer.canShowMixedTimelineSetting(in: tabItems)
    }

    var body: some View {
        List {
            if canShowMixedTimelineSetting {
                Section {
                    Toggle(isOn: Binding(get: {
                        enableMixedTimeline
                    }, set: { value in
                        tabItems = TabSettingsTabsReducer.setMixedTimelineEnabled(value, in: tabItems)
                    })) {
                        Text("tab_settings_enable_mixed_timeline_title")
                        Text("tab_settings_enable_mixed_timeline_desc")
                            .font(.caption)
                            .foregroundColor(.secondary)
                    }
                    if enableMixedTimeline {
                        MergePolicySettingsItem(
                            selected: Binding(get: {
                                systemHomeMergePolicy
                            }, set: { value in
                                tabItems = TabSettingsTabsReducer.setMixedTimelineEnabled(
                                    true,
                                    mergePolicy: value,
                                    in: tabItems
                                )
                            })
                        )
                    }
                }
            }
            Section {
                ForEach(tabItems, id: \.id) { item in
                    HStack(
                        spacing: 8
                    ) {
                        Label {
                            TimelineTabTitle(title: item.title)
                        } icon: {
                            TabIcon(tabItem: item)
                        }
                        Spacer()
                        Button {
                            if let group = item as? UiGroupTimelineTabItem, !isSystemHomeMixedTimeline(item) {
                                editGroup = group
                            } else {
                                editItem = item
                            }
                        } label: {
                            Image(fontAwesome: .pen)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Text("edit"))
                        Image(systemName: "line.3.horizontal")
                            .foregroundColor(.secondary)
                    }
                    .swipeActions(edge: .leading) {
                        Button {
                            if let group = item as? UiGroupTimelineTabItem, !isSystemHomeMixedTimeline(item) {
                                editGroup = group
                            } else {
                                editItem = item
                            }
                        } label: {
                            Label {
                                Text("edit")
                            } icon: {
                                Image(fontAwesome: .pen)
                            }
                        }
                    }
                    .swipeActions {
                        Button(role: .destructive) {
                            tabItems = TabSettingsTabsReducer.remove(id: item.id, from: tabItems)
                        } label: {
                            Label {
                                Text("delete")
                            } icon: {
                                Image(fontAwesome: .trash)
                            }
                        }
                    }
                }
                .onMove(perform: move)
            }
        }
        .overlay {
            if loadedTabs && tabItems.isEmpty {
                ListEmptyView("tab_settings_empty", icon: .tableList)
            }
        }
        .backportOnChange(of: presenter.state.homeTimelineTabs, initial: true) { oldValue, newValue in
            if !loadedTabs, case .success(let tabs) = onEnum(of: newValue) {
                tabItems = tabs.data.cast(UiTimelineTabItem.self)
                loadedTabs = true
            }
        }
        .navigationTitle("tab_settings_title")
        .toolbar {
            // iOS 15：同账号管理页——.onMove 需要编辑模式，缺 EditButton 拖不动。
            ToolbarItem(placement: .navigationBarLeading) {
                EditButton()
            }
            ToolbarItem(placement: .cancellationAction) {
                Button {
                    dismiss()
                } label: {
                    Image(fontAwesome: .xmark)
                }
                .accessibilityLabel(Text("Cancel"))
            }
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    Button {
                        showCreateGroup = true
                    } label: {
                        Text("tab_settings_add_group")
                    }
                    Button {
                        showAddTabSheet = true
                    } label: {
                        Text("tab_settings_add_tab")
                    }
                } label: {
                    Image(fontAwesome: .plus)
                }
                .accessibilityLabel(Text("add"))
            }
            ToolbarItem(placement: .confirmationAction) {
                Button(
//                    role: .confirm
                ) {
                    presenter.state.replaceHomeTimelineTabs(tabs: tabItems)
                    dismiss()
                } label: {
                    Image(fontAwesome: .check)
                }
                .accessibilityLabel(Text("done"))
            }
        }
        .sheet(isPresented: $showAddTabSheet) {
            NBNavigationStack {
                AddTabSheet(
                    selectedTabs: tabItems,
                    filterIsTimeline: true,
                    onDelete: { item in
                        tabItems = TabSettingsTabsReducer.remove(id: item.id, from: tabItems)
                    },
                    onAdd: { item in
                        tabItems = TabSettingsTabsReducer.add(item, to: tabItems)
                    },
                )
            }
        }

        .sheet(isPresented: Binding(get: {
            editGroup != nil
        }, set: { value in
            if !value {
                editGroup = nil
            }
        })) {
            NBNavigationStack {
                if let item = editGroup {
                    GroupConfigScreen(item: item) { updated in
                        upsertGroup(initialItem: item, updatedItem: updated)
                    }
                }
            }
        }
        .sheet(isPresented: $showCreateGroup) {
            NBNavigationStack {
                GroupConfigScreen(item: nil) { updated in
                    upsertGroup(initialItem: nil, updatedItem: updated)
                }
            }
        }
        .sheet(isPresented: Binding(get: {
            editItem != nil
        }, set: { value in
            if !value {
                editItem = nil
            }
        })) {
            NBNavigationStack {
                if let item = editItem {
                    EditTabSheet(onConfirm: { updated in
                        tabItems = TabSettingsTabsReducer.update(updated, in: tabItems)
                    }, tabItem: item)
                }
            }
        }
    }
    
    
    func move(from source: IndexSet, to destination: Int) {
        tabItems = TabSettingsTabsReducer.move(from: source, to: destination, in: tabItems)
    }

    private func isSystemHomeMixedTimeline(_ item: UiTimelineTabItem) -> Bool {
        item.isSystemHomeMixedTimeline
    }

    private var systemHomeMergePolicy: TimelineMergePolicy {
        TabSettingsTabsReducer.systemHomeMergePolicy(in: tabItems)
    }

    private func upsertGroup(
        initialItem: UiGroupTimelineTabItem?,
        updatedItem: UiGroupTimelineTabItem?
    ) {
        tabItems = TabSettingsTabsReducer.upsertGroup(
            initialItem: initialItem,
            updatedItem: updatedItem,
            in: tabItems
        )
    }
}

enum TabSettingsTabsReducer {
    static func isMixedTimelineEnabled(in tabs: [UiTimelineTabItem]) -> Bool {
        tabs.contains { $0.isSystemHomeMixedTimeline }
    }

    static func canShowMixedTimelineSetting(in tabs: [UiTimelineTabItem]) -> Bool {
        tabs.filter { !$0.isSystemHomeMixedTimeline }.count > 1
    }

    static func systemHomeMergePolicy(in tabs: [UiTimelineTabItem]) -> TimelineMergePolicy {
        tabs
            .compactMap { $0 as? UiGroupTimelineTabItem }
            .first(where: { $0.isSystemHomeMixedTimeline })?
            .mergePolicy ?? .timePerPage
    }

    static func setMixedTimelineEnabled(
        _ enabled: Bool,
        mergePolicy: TimelineMergePolicy? = nil,
        in tabs: [UiTimelineTabItem]
    ) -> [UiTimelineTabItem] {
        UiTimelineTabItemHelpers.shared.withSystemHomeMixedTimelineEnabled(
            tabs: tabs,
            enabled: enabled,
            mergePolicy: mergePolicy
        )
    }

    static func add(_ item: UiTimelineTabItem, to tabs: [UiTimelineTabItem]) -> [UiTimelineTabItem] {
        guard !tabs.contains(where: { $0.id == item.id }) else {
            return tabs
        }
        var updated = tabs
        updated.append(item)
        return syncSystemHomeMixedTimeline(updated)
    }

    static func remove(id: String, from tabs: [UiTimelineTabItem]) -> [UiTimelineTabItem] {
        var updated = tabs
        updated.removeAll { $0.id == id }
        return syncSystemHomeMixedTimeline(updated)
    }

    static func move(
        from source: IndexSet,
        to destination: Int,
        in tabs: [UiTimelineTabItem]
    ) -> [UiTimelineTabItem] {
        var updated = tabs
        updated.move(fromOffsets: source, toOffset: destination)
        return syncSystemHomeMixedTimeline(updated)
    }

    static func update(_ updatedItem: UiTimelineTabItem, in tabs: [UiTimelineTabItem]) -> [UiTimelineTabItem] {
        guard let index = tabs.firstIndex(where: { $0.id == updatedItem.id }) else {
            return tabs
        }
        var updated = tabs
        updated[index] = updatedItem
        return syncSystemHomeMixedTimeline(updated)
    }

    static func upsertGroup(
        initialItem: UiGroupTimelineTabItem?,
        updatedItem: UiGroupTimelineTabItem?,
        in tabs: [UiTimelineTabItem]
    ) -> [UiTimelineTabItem] {
        var updated = tabs
        let targetIndex = initialItem
            .flatMap { item in updated.firstIndex(where: { $0.id == item.id }) }
            ?? updated.count

        updated.removeAll { item in
            item.id == initialItem?.id || item.id == updatedItem?.id
        }

        if let updatedItem {
            updated.insert(updatedItem, at: min(targetIndex, updated.count))
        }
        return syncSystemHomeMixedTimeline(updated)
    }

    private static func syncSystemHomeMixedTimeline(_ tabs: [UiTimelineTabItem]) -> [UiTimelineTabItem] {
        guard isMixedTimelineEnabled(in: tabs) else {
            return tabs
        }
        return UiTimelineTabItemHelpers.shared.withSystemHomeMixedTimelineEnabled(
            tabs: tabs,
            enabled: true,
            mergePolicy: nil
        )
    }
}

struct EditTabSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.timelineAppearance) private var baseTimelineAppearance
    let onConfirm: (UiTimelineTabItem) -> Void
    let tabItem: UiTimelineTabItem
    let titleAndIconOnly: Bool
    @StateObject private var presenter: KotlinPresenter<EditTabPresenterState>
    @State private var text: String
    @State private var enabled: Bool
    @State private var filterConfig: TimelineFilterConfig
    @State private var appearancePatch: AppearancePatch
    @State private var showFilterSheet = false
    
    init(onConfirm: @escaping (UiTimelineTabItem) -> Void, tabItem: UiTimelineTabItem, titleAndIconOnly: Bool = false) {
        self.onConfirm = onConfirm
        self.tabItem = tabItem
        self.titleAndIconOnly = titleAndIconOnly
        self._presenter = .init(wrappedValue: .init(presenter: EditTabPresenter(tabItem: tabItem)))
        self.text = tabItem.title.text
        self.enabled = tabItem.enabled
        self.filterConfig = tabItem.filterConfig
        self.appearancePatch = tabItem.appearancePatch ?? TimelinePresentationAppearancePatchHelper.shared.empty
    }
    
    var body: some View {
        Form {
            TimelinePresentationEditor(
                text: $text,
                icon: Binding(get: {
                    presenter.state.icon
                }, set: { value in
                    presenter.state.setIcon(value: value)
                }),
                availableIcons: presenter.state.availableIcons,
                withAvatar: presenter.state.withAvatar,
                canUseAvatar: !titleAndIconOnly && presenter.state.canUseAvatar,
                onWithAvatarChange: { value in
                    presenter.state.setWithAvatar(value: value)
                },
                enabled: $enabled,
                filterConfig: $filterConfig,
                onEditFilter: {
                    showFilterSheet = true
                },
                showEnabled: !titleAndIconOnly && !tabItem.isSystemHomeMixedTimeline,
                showFilter: !titleAndIconOnly,
                showAppearanceOverrides: !titleAndIconOnly,
                timelineAppearance: TimelinePresentationAppearancePatchHelper.shared.resolve(
                    base: baseTimelineAppearance,
                    patch: appearancePatch
                ),
                appearancePatch: $appearancePatch,
                titlePlaceholder: "tab_settings_edit_title_placeholder"
            )
        }
        .sheet(isPresented: $showFilterSheet) {
            NBNavigationStack {
                TimelineFilterSheet(
                    initialFilterConfig: filterConfig,
                    onCancel: {
                        showFilterSheet = false
                    },
                    onConfirm: { updated in
                        filterConfig = updated
                        showFilterSheet = false
                    }
                )
            }
        }
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button {
                    dismiss()
                } label: {
                    Label {
                        Text("Close")
                    } icon: {
                        Image(fontAwesome: .xmark)
                    }
                }
            }
            ToolbarItem(placement: .confirmationAction) {
                Button(
//                    role: .confirm
                ) {
                    onConfirm(
                        tabItem.withPresentationOverrides(
                            title: text,
                            icon: presenter.state.icon,
                            appearancePatch: appearancePatch,
                            enabled: enabled,
                            filterConfig: filterConfig
                        )
                    )
                    dismiss()
                } label: {
                    Label {
                        Text("done")
                    } icon: {
                        Image(fontAwesome: .check)
                    }
                }
            }
        }
    }
}

struct AddTabSheet: View {
    @Environment(\.dismiss) private var dismiss
    @StateObject private var presenter: KotlinPresenter<AllTabsPresenterState>
    let selectedTabs: [UiTimelineTabItem]
    let onDelete: (UiTimelineTabItem) -> Void
    let onAdd: (UiTimelineTabItem) -> Void
    @State private var showAddRssSource = false
    @State private var importOpmlUrl: URL? = nil
    @State private var expandedSections: Set<String> = ["rss"]
    var body: some View {
        List {
            Section {
                DisclosureGroup(isExpanded: binding(for: "rss")) {
                    ForEach(presenter.state.rssTabs, id: \.id) { tabItem in
                        AddTabRow(
                            tabItem: tabItem,
                            isSelected: selectedTabs.contains(where: { $0.id == tabItem.id }),
                            onDelete: onDelete,
                            onAdd: onAdd
                        )
                    }
                    Button {
                        showAddRssSource = true
                    } label: {
                        Label {
                            Text("add_rss_title")
                        } icon: {
                            Image(fontAwesome: .plus)
                        }
                    }
                    .buttonStyle(.plain)
                } label: {
                    Label {
                        Text("rss_title")
                    } icon: {
                        Image(fontAwesome: .squareRss)
                    }
                }
            }
            if !presenter.state.guestPluginTabs.isEmpty {
                Section {
                    ForEach(presenter.state.guestPluginTabs, id: \.platformId) { group in
                        DisclosureGroup(isExpanded: binding(for: "guest-plugin-\(group.platformId)")) {
                            ForEach(group.tabs, id: \.id) { tabItem in
                                AddTabRow(
                                    tabItem: tabItem,
                                    isSelected: selectedTabs.contains(where: { $0.id == tabItem.id }),
                                    onDelete: onDelete,
                                    onAdd: onAdd
                                )
                            }
                        } label: {
                            Label {
                                TimelineTabTitle(title: group.title)
                            } icon: {
                                TabIcon(icon: group.icon, size: 20)
                            }
                        }
                    }
                }
            }
            StateView(state: presenter.state.accountTabs) { accountTabs in
                let tabs = accountTabs.cast(AllTabsPresenterStateAccountTabs.self)
                Section {
                    ForEach(0..<tabs.count, id: \.self) { index in
                        let item = tabs[index]
                        DisclosureGroup(isExpanded: binding(for: "account-\(item.profile.key)")) {
                            AccountTabListView(
                                accountTabs: item,
                                selectedTabs: selectedTabs,
                                expandedSections: $expandedSections,
                                onDelete: onDelete,
                                onAdd: onAdd
                            )
                        } label: {
                            Label {
                                Text(item.profile.handle.display)
                            } icon: {
                                AvatarView(data: item.profile.avatar)
                                    .frame(width: 20, height: 20)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("tab_settings_add_tab")
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button {
                    dismiss()
                } label: {
                    Label {
                        Text("done")
                    } icon: {
                        Image(fontAwesome: .check)
                    }
                }
                .accessibilityLabel(Text("done"))
                .accessibilityIdentifier("add-tab-sheet-done")
            }
        }
        .sheet(isPresented: $showAddRssSource) {
            NBNavigationStack {
                EditRssSheet(id: nil, showPinToHomeTabs: false, onImportOPML: { url in
                    importOpmlUrl = url
                })
            }
        }
        .sheet(item: $importOpmlUrl) { url in
            NBNavigationStack {
                ImportOPMLScreen(url: url)
            }
        }
    }
    
    private func binding(for key: String) -> Binding<Bool> {
        Binding(
            get: { expandedSections.contains(key) },
            set: { isExpanded in
                if isExpanded {
                    expandedSections.insert(key)
                } else {
                    expandedSections.remove(key)
                }
            }
        )
    }
}

struct AccountTabListView: View {
    let accountTabs: AllTabsPresenterStateAccountTabs
    let selectedTabs: [UiTimelineTabItem]
    @Binding var expandedSections: Set<String>
    let onDelete: (UiTimelineTabItem) -> Void
    let onAdd: (UiTimelineTabItem) -> Void
    var body: some View {
        ForEach(0..<accountTabs.tabs.count, id: \.self) { index in
            let tabItem = accountTabs.tabs[index]
            DisclosureGroup(isExpanded: binding(for: "account-\(accountTabs.profile.key)-extra-\(index)")) {
                PagingView(data: tabItem.data) { item in
                    AddTabRow(
                        tabItem: item,
                        isSelected: selectedTabs.contains(where: { $0.id == item.id }),
                        onDelete: onDelete,
                        onAdd: onAdd
                    )
                } loadingContent: {
                    UiListPlaceholder()
                }
            } label: {
                Text(title(at: index))
            }
        }
    }
    
    private func binding(for key: String) -> Binding<Bool> {
        Binding(
            get: { expandedSections.contains(key) },
            set: { isExpanded in
                if isExpanded {
                    expandedSections.insert(key)
                } else {
                    expandedSections.remove(key)
                }
            }
        )
    }
    
    private func title(at index: Int) -> LocalizedStringKey {
        LocalizedStringKey(accountTabs.tabs[index].title.text)
    }
}

private struct AddTabRow: View {
    let tabItem: UiTimelineTabItem
    let isSelected: Bool
    let onDelete: (UiTimelineTabItem) -> Void
    let onAdd: (UiTimelineTabItem) -> Void
    
    var body: some View {
        Button {
            if isSelected {
                onDelete(tabItem)
            } else {
                onAdd(tabItem)
            }
        } label: {
            HStack {
                Label {
                    TimelineTabTitle(title: tabItem.title)
                } icon: {
                    TabIcon(tabItem: tabItem)
                }
                Spacer()
                Image(fontAwesome: isSelected ? .minus : .plus)
                    .foregroundColor(isSelected ? .red : .accentColor)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(Text(isSelected ? "tab_settings_remove" : "tab_settings_add"))
        .accessibilityValue(Text(isSelected ? "selected" : "not_selected"))
    }
}

extension AddTabSheet {
    init(
        selectedTabs: [UiTimelineTabItem],
        filterIsTimeline: Bool,
        onDelete: @escaping (UiTimelineTabItem) -> Void,
        onAdd: @escaping (UiTimelineTabItem) -> Void,
    ) {
        self.selectedTabs = selectedTabs
        self.onDelete = onDelete
        self.onAdd = onAdd
        self._presenter = .init(wrappedValue: .init(presenter: AllTabsPresenter()))
    }
}
