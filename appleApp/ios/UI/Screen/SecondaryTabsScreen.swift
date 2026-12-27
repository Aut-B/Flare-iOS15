import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI

struct SecondaryTabsScreen: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let onTabSelected: (Route) -> Void
    @State private var presenter = KotlinPresenter(presenter: SecondaryTabsPresenter())
    @State private var aiAgentEnabledPresenter = KotlinPresenter(presenter: AiAgentEnabledPresenter())
    var body: some View {
        Group {
            if #available(iOS 18.0, *) {
                Router { _ in
                    content
                }
            } else {
                content
            }
        }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button {
                    dismiss()
                } label: {
                    Image(fontAwesome: .xmark)
                }
                .accessibilityLabel(Text("Close"))
            }
        }
    }

    private var content: some View {
        let avatarSize = AvatarScaleRole.standard.scaledSize(for: dynamicTypeSize)
        return List {
            Section {
                StateView(state: presenter.state.items) { data in
                    let items = data.cast(SecondaryTabsPresenter.Item.self)
                    ForEach(items, id: \.accountKey) { item in
                        let tabs = item.tabs.compactMap { tab in
                            route(for: tab).map { (tab: tab, route: $0) }
                        }
                        DisclosureGroup {
                            ForEach(tabs, id: \.tab) { destination in
                                Button {
                                    onTabSelected(destination.route)
                                } label: {
                                    Label {
                                        Text(destination.tab.title.text)
                                    } icon: {
                                        Image(fontAwesome: destination.tab.icon.fontAwesomeIcon)
                                    }
                                    // DisclosureGroup already indents children by 20 pt.
                                    .padding(.leading, avatarSize + 8 - 20)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                        } label: {
                            StateView(state: item.user) { user in
                                UserCompatView(data: user, showsAvatarInitial: true)
                                    .alignmentGuide(.listRowSeparatorLeading) { _ in avatarSize + 8 }
                            }
                        }
                    }
                }
                Button {
                    onTabSelected(.serviceSelect)
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "plus")
                            .font(.body.weight(.medium))
                            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                            .frame(width: 34, height: 34)
                            .background(.tint.opacity(0.1), in: Circle())
                            .frame(width: avatarSize)
                            .accessibilityHidden(true)
                        Text("add_account")
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
            } header: {
                Text("account_management_title")
            }

            Section {
                NavigationLink(value: Route.draftBox) {
                    Label {
                        Text("Drafts")
                    } icon: {
                        Image(fontAwesome: .penToSquare)
                    }
                }
                NavigationLink(value: Route.rssManagement) {
                    Label {
                        Text("settings_rss_management_title")
                    } icon: {
                        Image(fontAwesome: .squareRss)
                    }
                }
                NavigationLink(value: Route.localHostory) {
                    Label {
                        Text("local_history_title")
                    } icon: {
                        Image(fontAwesome: .clockRotateLeft)
                    }
                }
                if aiAgentEnabledPresenter.state.enabled {
                    NavigationLink(value: Route.agentHistory) {
                        Label {
                            Text("agent_history_title")
                        } icon: {
                            Image(fontAwesome: .robot)
                        }
                    }
                }
                NavigationLink(value: Route.settings) {
                    Label {
                        Text("settings_title")
                    } icon: {
                        Image(fontAwesome: .gear)
                    }
                }
            }
        }
    }
}

func route(for tab: SecondaryTabsPresenter.Tab) -> Route? {
    switch onEnum(of: tab.destination) {
    case .route(let destination):
        return Route.fromDeepLinkRoute(deeplinkRoute: destination.route)
    case .timeline(let destination):
        return .timeline(destination.tabItem)
    }
}
