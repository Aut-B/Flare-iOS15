import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import SwiftUI
import NavigationBackport
import UniformTypeIdentifiers

struct RssScreen: View {
    @StateObject private var presenter = KotlinPresenter(presenter: RssListWithTabsPresenter())
    @State private var showAddSheet = false
    @State private var selectedEditItem: UiRssSource? = nil
    @State private var importOpmlUrl: URL? = nil
    @State private var exportedOPMLContent: String? = nil

    var body: some View {
        List {
            ForEach(presenter.state.sources, id: \.id) { item in
                let isPinned = pinnedState(for: item)
                NBNavigationLink(value: Route.timeline(
                    presenter.state.timelineTabItem(item: item)
                )) {
                    HStack(spacing: 12) {
                        UiRssView(data: item)
                        Spacer()
                        if let isPinned {
                            Button {
                                togglePin(item, isPinned: isPinned)
                            } label: {
                                Image(systemName: isPinned ? "pin.fill" : "pin")
                                    .foregroundStyle(isPinned ? Color.accentColor : Color.secondary)
                            }
                            .accessibilityLabel(Text("rss_sources_pinned_in_tabs"))
                            .accessibilityValue(Text(isPinned ? "selected" : "not_selected"))
                            .accessibilityIdentifier("rss-pin-button-\(item.id)")
                            .buttonStyle(.plain)
                        }
                        Button {
                            selectedEditItem = item
                        } label: {
                            Image(fontAwesome: .pen)
                        }
                        .accessibilityLabel(Text("edit_rss_title"))
                        .buttonStyle(.plain)
                    }
                }
                .swipeActions(edge: .leading) {
                    if let isPinned {
                        Button {
                            togglePin(item, isPinned: isPinned)
                        } label: {
                            Label {
                                Text(isPinned ? "tab_settings_remove" : "rss_sources_pinned_in_tabs")
                            } icon: {
                                Image(systemName: isPinned ? "pin.slash" : "pin")
                            }
                        }
                        .tint(isPinned ? .orange : .accentColor)
                    }
                }
                .swipeActions {
                    Button(role: .destructive) {
                        presenter.state.delete(id: Int32(item.id))
                    } label: {
                        Label {
                            Text("delete")
                        } icon: {
                            Image(fontAwesome: .trash)
                        }
                    }
                }
            }
        }
        .overlay {
            if !presenter.state.loading && presenter.state.sources.isEmpty {
                ListEmptyView("empty_rss_sources", icon: .squareRss)
            }
        }
        .navigationTitle("rss_title")
        .toolbar {
            ToolbarItem {
                // iOS 15 的 ToolbarContentBuilder 没有 buildIf，条件搬进 ToolbarItem 内部
                if !presenter.state.sources.isEmpty {
                    Button {
                        Task {
                            exportedOPMLContent = try? await ExportOPMLPresenter().export()
                        }
                    } label: {
                        Image(fontAwesome: .fileExport)
                    }
                    .accessibilityLabel(Text("export_opml"))
                    .fileExporter(
                        isPresented: Binding(
                            get: { exportedOPMLContent != nil },
                            set: { newValue in
                                if !newValue {
                                    exportedOPMLContent = nil
                                }
                            }
                        ),
                        document: OPMLFile(initialText: exportedOPMLContent ?? ""),
                        // iOS 15 回退：显式指定 contentType，走 iOS 14 起就有的重载，
                        // 避免编译器选中 iOS 17 的 contentTypes 版本。
                        contentType: .opml,
                        defaultFilename: "flare_export.opml"
                    ) { _ in
                        exportedOPMLContent = nil
                    }
                }
            }

            ToolbarItem(placement: .primaryAction) {
                Button {
                    showAddSheet = true
                } label: {
                    Image(fontAwesome: .plus)
                }
                .accessibilityLabel(Text("add_rss_title"))
            }
        }
        .sheet(isPresented: $showAddSheet) {
            NBNavigationStack {
                EditRssSheet(id: nil, onImportOPML: { url in
                    showAddSheet = false
                    importOpmlUrl = url
                })
            }
        }
        .sheet(item: $selectedEditItem) { item in
            NBNavigationStack {
                EditRssSheet(
                    id: Int(item.id),
                    initialUrl: item.url,
                    initialDisplayMode: item.displayMode,
                    onImportOPML: { url in
                        importOpmlUrl = url
                    }
                )
            }
        }
        .sheet(item: $importOpmlUrl) { url in
            NBNavigationStack {
                ImportOPMLScreen(url: url)
            }
        }
    }

    private func pinnedState(for item: UiRssSource) -> Bool? {
        guard case .success(let pins) = onEnum(of: presenter.state.pins) else {
            return nil
        }
        return pins.data.contains(item: item)
    }

    private func togglePin(_ item: UiRssSource, isPinned: Bool) {
        if isPinned {
            presenter.state.unpinTab(item: item)
        } else {
            presenter.state.pinTab(item: item)
        }
    }
}

extension URL: Identifiable {
    public var id: String { absoluteString }
}
