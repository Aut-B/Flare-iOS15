<script lang="ts">
	import { onMount, untrack } from 'svelte';
	import FaIcon from '$lib/components/FaIcon.svelte';
	import RichText from '$lib/components/RichText.svelte';
	import { initials } from '$lib/components/UiTimeline/post/postUtils';
	import { distinctHashtagDescription } from '$lib/components/search/hashtagDescription';
	import { useDeepLink } from '$lib/deeplink/deepLink.svelte';
	import { m } from '$lib/paraglide/messages.js';
	import {
		createSearchSuggestionsPresenterController,
		type AccountType,
		type UiHashtag,
		type UiProfile,
	} from '@flare/web-presenters/searchSuggestions.svelte';
	import type { ClickEvent as TimelineClickEvent } from '@flare/web-presenters/timeline.svelte';

	let {
		accountType,
		query,
		open = false,
		canSearch = true,
		onSelectKeyword,
		onSelectHashtag,
		onClose,
	}: {
		accountType: AccountType;
		query: string;
		open?: boolean;
		canSearch?: boolean;
		onSelectKeyword: (keyword: string) => void;
		onSelectHashtag: (hashtag: UiHashtag) => void;
		onClose?: () => void;
	} = $props();

	const deepLink = useDeepLink();
	const controller = createSearchSuggestionsPresenterController(untrack(() => accountType));
	const suggestions = controller.state;

	let mounted = false;
	let lastAccountKey = '';
	let lastQuery = '';

	onMount(() => {
		mounted = true;
		controller.mount();
		syncAccountType(accountType);
		syncDraftQuery(query);
		return () => {
			mounted = false;
			controller.close();
		};
	});

	$effect(() => {
		const nextAccountType = accountType;
		if (!mounted) return;
		syncAccountType(nextAccountType);
	});

	$effect(() => {
		const nextQuery = query;
		if (!mounted) return;
		syncDraftQuery(nextQuery);
	});

	function syncAccountType(next: AccountType): void {
		const key = JSON.stringify(next);
		if (key === lastAccountKey) return;
		lastAccountKey = key;
		suggestions.updateAccountType(next);
	}

	function syncDraftQuery(next: string): void {
		if (next === lastQuery) return;
		lastQuery = next;
		suggestions.updateDraftQuery(next);
	}

	export function recordKeyword(keyword: string): void {
		const normalized = keyword.trim();
		if (!normalized) return;
		suggestions.recordKeyword(normalized);
	}

	const trimmedQuery = $derived(query.trim());
	const isFiltering = $derived(trimmedQuery.length > 0);
	const hasRemoteSuggestions = $derived(
		isFiltering &&
			(suggestions.suggestedHashtags.length > 0 || suggestions.suggestedUsers.length > 0),
	);
	const showRecentProfiles = $derived(!hasRemoteSuggestions && suggestions.recentProfiles.length > 0);
	const showRecentKeywords = $derived(!hasRemoteSuggestions && suggestions.recentKeywords.length > 0);
	const showSuggestedHashtags = $derived(isFiltering && suggestions.suggestedHashtags.length > 0);
	const showSuggestedUsers = $derived(isFiltering && suggestions.suggestedUsers.length > 0);
	const showLoading = $derived(isFiltering && suggestions.canSuggest && suggestions.isLoadingSuggestions);
	const visible = $derived(
		open &&
			(showRecentProfiles ||
				showRecentKeywords ||
				showSuggestedHashtags ||
				showSuggestedUsers ||
				showLoading),
	);

	function profileKey(user: UiProfile): string {
		return `${user.key.host}:${user.key.id}`;
	}

	function handleSelectProfile(user: UiProfile): void {
		suggestions.recordSearchedProfileByKey(user.key);
		if (deepLink.canPerformClickEvent(user.clickEvent)) {
			deepLink.performClickEvent(user.clickEvent as unknown as TimelineClickEvent);
		}
		onClose?.();
	}

	function handleSelectKeyword(keyword: string): void {
		if (!canSearch) return;
		suggestions.recordKeyword(keyword);
		onSelectKeyword(keyword);
		onClose?.();
	}

	function handleSelectHashtag(hashtag: UiHashtag): void {
		if (!canSearch) return;
		suggestions.recordKeyword(hashtag.searchContent);
		onSelectHashtag(hashtag);
		onClose?.();
	}
</script>

{#if visible}
	<div
		class="suggestions-panel rounded-box border border-base-300 bg-base-100 shadow-lg"
		role="region"
		aria-label={m.searchTitle()}
	>
		{#if showRecentProfiles}
			<section class="suggestion-section">
				<div class="section-header">
					<span>{m.searchRecentAccounts()}</span>
					{#if !isFiltering}
						<button
							class="btn btn-ghost btn-xs clear-btn"
							type="button"
							onclick={() => suggestions.clearSearchedProfiles()}
						>
							{m.searchClearAll()}
						</button>
					{/if}
				</div>
				<ul class="suggestion-list">
					{#each suggestions.recentProfiles as user (profileKey(user))}
						{@const label = user.name.innerText || user.handle.display || user.handle.raw}
						<li class="suggestion-row">
							<button
								class="suggestion-main"
								type="button"
								onclick={() => handleSelectProfile(user)}
							>
								<span class="suggested-avatar">
									{#if user.avatar?.url}
										<img src={user.avatar.url} alt="" loading="lazy" />
									{:else}
										<span>{initials(label)}</span>
									{/if}
								</span>
								<span class="suggestion-copy">
									<span class="suggested-user-name">
										<RichText text={user.name} className="suggestion-rich-name" maxLines={1} />
									</span>
									<span class="suggestion-subtitle">{user.handle.display || user.handle.raw}</span>
								</span>
							</button>
							<button
								class="btn btn-ghost btn-square btn-xs"
								type="button"
								aria-label={m.actionDelete()}
								title={m.actionDelete()}
								onclick={(event) => {
									event.stopPropagation();
									suggestions.deleteSearchedProfile(user.key);
								}}
							>
								<FaIcon name="Close" size={12} />
							</button>
						</li>
					{/each}
				</ul>
			</section>
		{/if}

		{#if showRecentKeywords}
			<section class="suggestion-section">
				<div class="section-header">
					<span>{m.searchRecentKeywords()}</span>
					{#if !isFiltering}
						<button
							class="btn btn-ghost btn-xs clear-btn"
							type="button"
							onclick={() => suggestions.clearKeywords()}
						>
							{m.searchClearAll()}
						</button>
					{/if}
				</div>
				<ul class="suggestion-list">
					{#each suggestions.recentKeywords as item (item.keyword)}
						<li class="suggestion-row">
							<button
								class="suggestion-main"
								type="button"
								disabled={!canSearch}
								onclick={() => handleSelectKeyword(item.keyword)}
							>
								<FaIcon name="ClockRotateLeft" size={13} />
								<span class="suggestion-label">{item.keyword}</span>
							</button>
							<button
								class="btn btn-ghost btn-square btn-xs"
								type="button"
								aria-label={m.actionDelete()}
								title={m.actionDelete()}
								onclick={(event) => {
									event.stopPropagation();
									suggestions.deleteKeyword(item.keyword);
								}}
							>
								<FaIcon name="Close" size={12} />
							</button>
						</li>
					{/each}
				</ul>
			</section>
		{/if}

		{#if showLoading}
			<div class="suggestions-loading" role="status">
				<span class="loading loading-spinner loading-xs"></span>
				<span>{m.searchSuggestionsLoading()}</span>
			</div>
		{/if}

		{#if showSuggestedHashtags}
			<section class="suggestion-section">
				<div class="section-header">
					<span>{m.searchTabHashtags()}</span>
				</div>
				<ul class="suggestion-list">
					{#each suggestions.suggestedHashtags as hashtag (hashtag.hashtag + ':' + hashtag.searchContent)}
						{@const desc = distinctHashtagDescription(hashtag)}
						<li class="suggestion-row">
							<button
								class="suggestion-main"
								type="button"
								disabled={!canSearch}
								onclick={() => handleSelectHashtag(hashtag)}
							>
								<FaIcon name="Search" size={13} />
								<span class="suggestion-copy">
									<span class="suggestion-label">{hashtag.hashtag}</span>
									{#if desc}
										<span class="suggestion-subtitle">{desc}</span>
									{/if}
								</span>
							</button>
						</li>
					{/each}
				</ul>
			</section>
		{/if}

		{#if showSuggestedUsers}
			<section class="suggestion-section">
				<div class="section-header">
					<span>{m.searchUsers()}</span>
				</div>
				<ul class="suggestion-list">
					{#each suggestions.suggestedUsers as user (profileKey(user))}
						{@const label = user.name.innerText || user.handle.display || user.handle.raw}
						<li class="suggestion-row">
							<button
								class="suggestion-main"
								type="button"
								onclick={() => handleSelectProfile(user)}
							>
								<span class="suggested-avatar">
									{#if user.avatar?.url}
										<img src={user.avatar.url} alt="" loading="lazy" />
									{:else}
										<span>{initials(label)}</span>
									{/if}
								</span>
								<span class="suggestion-copy">
									<span class="suggested-user-name">
										<RichText text={user.name} className="suggestion-rich-name" maxLines={1} />
									</span>
									<span class="suggestion-subtitle">{user.handle.display || user.handle.raw}</span>
								</span>
							</button>
						</li>
					{/each}
				</ul>
			</section>
		{/if}
	</div>
{/if}

<style>
	.suggestions-panel {
		position: absolute;
		top: calc(100% + 0.35rem);
		left: 0;
		right: 0;
		z-index: 40;
		display: grid;
		max-height: min(70vh, 28rem);
		overflow-y: auto;
		gap: 0.25rem;
		padding: 0.5rem;
	}

	.suggestion-section {
		display: grid;
		min-width: 0;
		gap: 0.25rem;
	}

	.suggestion-section + .suggestion-section {
		border-top: 1px solid var(--color-base-200);
		padding-top: 0.4rem;
		margin-top: 0.15rem;
	}

	.section-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		padding: 0.1rem 0.4rem;
		font-size: 0.72rem;
		font-weight: 700;
		letter-spacing: 0.02em;
		color: color-mix(in oklab, var(--color-base-content) 60%, transparent);
	}

	.clear-btn {
		height: auto;
		min-height: 0;
		padding: 0.15rem 0.35rem;
		font-size: 0.72rem;
		font-weight: 600;
	}

	.suggested-avatar {
		display: grid;
		place-items: center;
		overflow: hidden;
		border-radius: 999px;
		background: color-mix(in oklab, var(--color-primary) 14%, var(--color-base-200));
		color: color-mix(in oklab, var(--color-base-content) 75%, transparent);
		font-weight: 700;
		width: 2rem;
		height: 2rem;
		flex: 0 0 auto;
		font-size: 0.7rem;
	}

	.suggested-avatar img {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}

	.suggestion-list {
		display: grid;
		gap: 0.1rem;
		margin: 0;
		padding: 0;
		list-style: none;
	}

	.suggestion-row {
		display: flex;
		min-width: 0;
		align-items: center;
		gap: 0.25rem;
	}

	.suggestion-main {
		display: flex;
		flex: 1 1 auto;
		min-width: 0;
		align-items: center;
		gap: 0.55rem;
		border: 0;
		border-radius: var(--radius-box);
		background: transparent;
		color: var(--color-base-content);
		cursor: pointer;
		padding: 0.42rem 0.5rem;
		text-align: left;
	}

	.suggestion-main:hover:not(:disabled),
	.suggestion-main:focus-visible:not(:disabled) {
		background: var(--color-base-200);
		outline: none;
	}

	.suggestion-main:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.suggestion-copy {
		display: grid;
		min-width: 0;
		flex: 1 1 auto;
		gap: 0.05rem;
	}

	.suggestion-label {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 0.86rem;
		line-height: 1.25;
	}

	.suggested-user-name {
		min-width: 0;
		font-size: 0.86rem;
		font-weight: 600;
		line-height: 1.25;
	}

	.suggested-user-name :global(.suggestion-rich-name),
	.suggested-user-name :global(.suggestion-rich-name p),
	.suggested-user-name :global(.suggestion-rich-name .rt-block) {
		display: inline;
		margin: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.suggestion-subtitle {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 0.74rem;
		color: color-mix(in oklab, var(--color-base-content) 60%, transparent);
	}

	.suggestions-loading {
		display: flex;
		align-items: center;
		gap: 0.45rem;
		padding: 0.45rem 0.6rem;
		font-size: 0.78rem;
		color: color-mix(in oklab, var(--color-base-content) 65%, transparent);
	}
</style>
