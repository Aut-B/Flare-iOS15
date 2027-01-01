import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI

struct IOSSearchSuggestionContent: View {
    let state: SearchSuggestionsState
    let agentEnabled: Bool
    let onSubmitQuery: (String) -> Void
    let onSelectProfile: (UiProfile) -> Void
    let onAskAi: (String?) -> Void

    var body: some View {
        let trimmedDraft = state.draftQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasDraft = !trimmedDraft.isEmpty
        let recentProfiles = state.recentProfiles
        let recentKeywords = state.recentKeywords
        let suggestedHashtags = state.suggestedHashtags
        let suggestedUsers = state.suggestedUsers
        let sections = SearchSuggestionSections.resolve(
            draftQuery: state.draftQuery,
            recentProfileCount: recentProfiles.count,
            recentKeywordCount: recentKeywords.count,
            suggestedHashtagCount: suggestedHashtags.count,
            suggestedUserCount: suggestedUsers.count,
            isLoadingSuggestions: state.isLoadingSuggestions
        )

        if hasDraft {
            Section {
                Button {
                    onSubmitQuery(trimmedDraft)
                } label: {
                    Label {
                        Text(verbatim: FlareAppleUILocalization.string("search_for_query", arguments: [trimmedDraft]))
                            .lineLimit(1)
                    } icon: {
                        Image(fontAwesome: .magnifyingGlass)
                            .foregroundStyle(.secondary)
                    }
                }
                .foregroundStyle(.primary)

                if agentEnabled {
                    Button {
                        onAskAi(trimmedDraft)
                    } label: {
                        Label {
                            Text(verbatim: FlareAppleUILocalization.string("search_ask_ai_query", arguments: [trimmedDraft]))
                                .lineLimit(1)
                        } icon: {
                            Image(fontAwesome: .robot)
                                .foregroundStyle(Color.accentColor)
                        }
                    }
                    .foregroundStyle(.primary)
                }
            }

            if sections.showsRecentProfiles {
                recentProfilesSection(profiles: recentProfiles, showsClear: false)
            }

            if sections.showsRecentKeywords {
                recentKeywordsSection(keywords: recentKeywords, showsClear: false)
            }

            if sections.showsSuggestedHashtags || sections.showsLoadingSuggestions {
                suggestedHashtagsSection(
                    hashtags: suggestedHashtags,
                    isLoading: sections.showsLoadingSuggestions
                )
            }

            if sections.showsSuggestedUsers {
                suggestedUsersSection(users: suggestedUsers)
            }
        } else {
            if sections.showsRecentProfiles {
                recentProfilesSection(
                    profiles: recentProfiles,
                    showsClear: sections.showsClearRecentProfiles
                )
            }

            if sections.showsRecentKeywords {
                recentKeywordsSection(
                    keywords: recentKeywords,
                    showsClear: sections.showsClearRecentKeywords
                )
            }

            if agentEnabled {
                Section {
                    Button {
                        onAskAi(nil)
                    } label: {
                        Label {
                            Text("search_ask_ai", bundle: FlareAppleUILocalization.bundle)
                        } icon: {
                            Image(fontAwesome: .robot)
                                .foregroundStyle(Color.accentColor)
                        }
                    }
                    .foregroundStyle(.primary)
                }
            }
        }
    }

    private func recentProfilesSection(profiles: [UiProfile], showsClear: Bool) -> some View {
        Section {
            ForEach(profiles, id: \.key) { profile in
                HStack(spacing: 8) {
                    Button {
                        onSelectProfile(profile)
                    } label: {
                        UserCompatView(data: profile)
                            .allowsHitTesting(false)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Button {
                        state.deleteSearchedProfile(userKey: profile.key)
                    } label: {
                        Image(fontAwesome: .xmark)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .frame(width: 28, height: 28)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("delete", bundle: FlareAppleUILocalization.bundle))
                }
                .swipeActions(edge: .trailing) {
                    Button(role: .destructive) {
                        state.deleteSearchedProfile(userKey: profile.key)
                    } label: {
                        Label {
                            Text("delete", bundle: FlareAppleUILocalization.bundle)
                        } icon: {
                            Image(systemName: "trash")
                        }
                    }
                }
            }
        } header: {
            sectionHeader(
                titleKey: "search_recent_accounts",
                showsClear: showsClear,
                onClear: { state.clearSearchedProfiles() }
            )
        }
    }

    private func recentKeywordsSection(keywords: [UiSearchHistory], showsClear: Bool) -> some View {
        Section {
            ForEach(keywords, id: \.keyword) { item in
                HStack(spacing: 8) {
                    Button {
                        onSubmitQuery(item.keyword)
                    } label: {
                        Label {
                            Text(item.keyword)
                                .flarePrimaryText()
                                .lineLimit(1)
                        } icon: {
                            Image(fontAwesome: .clockRotateLeft)
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Button {
                        state.deleteKeyword(keyword: item.keyword)
                    } label: {
                        Image(fontAwesome: .xmark)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .frame(width: 28, height: 28)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("delete", bundle: FlareAppleUILocalization.bundle))
                }
                .swipeActions(edge: .trailing) {
                    Button(role: .destructive) {
                        state.deleteKeyword(keyword: item.keyword)
                    } label: {
                        Label {
                            Text("delete", bundle: FlareAppleUILocalization.bundle)
                        } icon: {
                            Image(systemName: "trash")
                        }
                    }
                }
            }
        } header: {
            sectionHeader(
                titleKey: "search_recent_keywords",
                showsClear: showsClear,
                onClear: { state.clearKeywords() }
            )
        }
    }

    private func suggestedHashtagsSection(hashtags: [UiHashtag], isLoading: Bool) -> some View {
        Section {
            ForEach(Array(hashtags.enumerated()), id: \.offset) { _, item in
                Button {
                    onSubmitQuery(item.searchContent)
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "number")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                            .frame(width: 20)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.hashtag)
                                .font(.body.weight(.medium))
                                .flarePrimaryText()
                                .lineLimit(1)
                            if let description = distinctHashtagDescription(item) {
                                Text(description)
                                    .font(.caption)
                                    .flareSecondaryText()
                                    .lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        } header: {
            HStack(spacing: 8) {
                Text("search_tab_hashtags", bundle: FlareAppleUILocalization.bundle)
                if isLoading {
                    ProgressView()
                        .controlSize(.small)
                }
            }
        }
    }

    private func suggestedUsersSection(users: [UiProfile]) -> some View {
        Section {
            ForEach(users, id: \.key) { user in
                Button {
                    onSelectProfile(user)
                } label: {
                    UserCompatView(data: user)
                        .allowsHitTesting(false)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        } header: {
            Text("search_tab_users", bundle: FlareAppleUILocalization.bundle)
        }
    }

    private func sectionHeader(
        titleKey: String,
        showsClear: Bool,
        onClear: @escaping () -> Void
    ) -> some View {
        HStack(spacing: 8) {
            Text(FlareAppleUILocalization.string(titleKey))
            Spacer(minLength: 8)
            if showsClear {
                Button(action: onClear) {
                    Text("search_clear_all", bundle: FlareAppleUILocalization.bundle)
                        .font(.caption.weight(.medium))
                }
                .buttonStyle(.borderless)
                .textCase(nil)
            }
        }
    }
}
