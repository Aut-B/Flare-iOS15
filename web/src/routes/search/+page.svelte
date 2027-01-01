<script lang="ts">
	import { untrack } from 'svelte';
	import {
		accountSegment as formatAccountSegment,
		parseAccountType,
		searchAccountSegment,
	} from '$lib/deeplink/accountRoute';
	import {
		buildSearchUrl,
		parseSearchRoute,
		resolveSearchUrlSync,
		withSearchTab,
	} from '$lib/deeplink/searchRoute';
	import { distinctHashtagDescription } from '$lib/components/search/hashtagDescription';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import AppBackButton from '$lib/components/AppBackButton.svelte';
	import AppTopBar from '$lib/components/AppTopBar.svelte';
	import FaIcon from '$lib/components/FaIcon.svelte';
	import RichText from '$lib/components/RichText.svelte';
	import SearchGalleryGrid from '$lib/components/search/SearchGalleryGrid.svelte';
	import SearchSuggestionsPanel from '$lib/components/search/SearchSuggestionsPanel.svelte';
	import TimelineList from '$lib/components/UiTimeline/TimelineList.svelte';
	import UserDisplay from '$lib/components/user/UserDisplay.svelte';
	import { localizedUiText } from '$lib/i18n/uiStrings';
	import { m } from '$lib/paraglide/messages.js';
	import { useReactiveRetainedPresenter } from '$lib/presenter/presenterStore.svelte';
	import {
		createSearchPresenterController,
		type PagingState,
		type UiProfile as SearchUiProfile,
	} from '@flare/web-presenters/search.svelte';
	import type {
		PagingState as TimelinePagingState,
		UiProfile as TimelineUiProfile,
		UiRichText as TimelineUiRichText,
		UiTimelineV2,
	} from '@flare/web-presenters/timeline.svelte';

	const parsedRoute = $derived(parseSearchRoute(page.url.searchParams));
	const requestedAccount = $derived(page.url.searchParams.get('account'));
	const accountSegment = $derived(requestedAccount ?? '');
	const searchQuerySegment = $derived(page.url.searchParams.get('q') ?? '');
	const accountType = $derived(parseAccountType(accountSegment));
	const search = useReactiveRetainedPresenter(
		() => `search:page:${JSON.stringify([requestedAccount, searchQuerySegment])}`,
		() =>
			createSearchPresenterController(
				accountType,
				requestedAccount === null ? '' : searchQuerySegment,
				untrack(() => parsedRoute.tab) ?? null,
				untrack(() => parsedRoute.filter) ?? null,
			),
		{ ttlMs: 0 },
	);

	let query = $state(untrack(() => page.url.searchParams.get('q') ?? ''));
	let showAccountMenu = $state(false);
	let suggestionsOpen = $state(false);
	let searchShellEl = $state<HTMLFormElement | null>(null);
	let suggestionsPanel = $state<SearchSuggestionsPanel | null>(null);

	let prevUrlTab = untrack(() => parsedRoute.tab ?? null);
	let prevUrlFilter = untrack(() => parsedRoute.filter ?? null);
	let defaultFilterScopeKey = '';
	const defaultFilterByTab = new Map<string, string>();
	let requestedUsersKey = '';
	let requestedUsersIndexes = new Set<number>();
	let requestedHashtagsKey = '';
	let requestedHashtagsIndexes = new Set<number>();

	const accounts = $derived(search.accounts.type === 'Success' ? search.accounts.data : []);
	const hasMultipleAccounts = $derived(accounts.length > 1);
	const hasQuery = $derived(searchQuerySegment.trim().length > 0);
	const showTabBar = $derived(search.tabs.length > 1 || search.selectedTabFilters.length > 1);
	const showFilterDropdown = $derived(search.selectedTabFilters.length > 1);
	const refreshing = $derived(search.isRefreshing);
	const userIndexes = $derived(pagingIndexes(search.selectedUsers));
	const hashtagIndexes = $derived(pagingIndexes(search.selectedHashtags));

	$effect(() => {
		query = searchQuerySegment;
	});

	$effect(() => {
		if (requestedAccount !== null || search.defaultAccountType.type !== 'Success') return;
		const segment = formatAccountSegment(search.defaultAccountType.data);
		navigateToSearch(
			buildSearchUrl({
				account: segment,
				q: searchQuerySegment,
				tab: parsedRoute.tab,
				filter: parsedRoute.filter,
			}),
			true,
		);
	});

	$effect(() => {
		const scopeKey = `${requestedAccount ?? ''}:${searchQuerySegment}`;
		if (scopeKey !== defaultFilterScopeKey) {
			defaultFilterScopeKey = scopeKey;
			defaultFilterByTab.clear();
		}
		const urlTab = parsedRoute.tab ?? null;
		const urlFilter = parsedRoute.filter ?? null;
		if (search.tabs.length === 0) return;

		if (
			urlFilter === null &&
			search.selectedTabId !== null &&
			search.selectedFilterId !== null &&
			!defaultFilterByTab.has(search.selectedTabId)
		) {
			defaultFilterByTab.set(search.selectedTabId, search.selectedFilterId);
		}

		const sync = resolveSearchUrlSync({
			urlTab,
			urlFilter,
			prevUrlTab,
			prevUrlFilter,
			tabIds: search.tabs.map((tab) => tab.id),
			selectedTabId: search.selectedTabId,
			filterIds: search.selectedTabFilters.map((option) => option.id),
			selectedFilterId: search.selectedFilterId,
			defaultFilterId:
				search.selectedTabId !== null ? (defaultFilterByTab.get(search.selectedTabId) ?? null) : null,
		});
		prevUrlTab = sync.nextPrevUrlTab;
		prevUrlFilter = sync.nextPrevUrlFilter;
		if (sync.selectTabId !== null) {
			search.selectTab(sync.selectTabId);
			return;
		}
		if (sync.selectFilterId !== null) {
			search.selectFilter(sync.selectFilterId);
		}
	});

	$effect(() => {
		const key =
			search.selectedUsers.type === 'Success'
				? `${requestedAccount}:${searchQuerySegment}:${search.selectedTabId}:${search.selectedFilterId}:success:${search.selectedUsers.itemCount}`
				: `${requestedAccount}:${searchQuerySegment}:${search.selectedTabId}:${search.selectedFilterId}:${search.selectedUsers.type}`;
		if (key === requestedUsersKey) return;
		requestedUsersKey = key;
		requestedUsersIndexes = new Set<number>();
	});

	$effect(() => {
		const key =
			search.selectedHashtags.type === 'Success'
				? `${requestedAccount}:${searchQuerySegment}:${search.selectedTabId}:${search.selectedFilterId}:success:${search.selectedHashtags.itemCount}`
				: `${requestedAccount}:${searchQuerySegment}:${search.selectedTabId}:${search.selectedFilterId}:${search.selectedHashtags.type}`;
		if (key === requestedHashtagsKey) return;
		requestedHashtagsKey = key;
		requestedHashtagsIndexes = new Set<number>();
	});

	function navigateToSearch(nextUrl: string, replace = false): void {
		const currentUrl = `${page.url.pathname}${page.url.search}`;
		if (nextUrl === currentUrl) return;
		void goto(nextUrl, replace ? { reset: false, replace: true } : { reset: false });
	}

	function submitSearch(): void {
		const next = query.trim();
		query = next;
		if (next) {
			suggestionsPanel?.recordKeyword(next);
		}
		suggestionsOpen = false;
		navigateToSearch(buildSearchUrl({ account: accountSegment, q: next }));
	}

	function clearSearch(): void {
		query = '';
	}

	function selectSuggestedKeyword(keyword: string): void {
		query = keyword;
		suggestionsOpen = false;
		navigateToSearch(buildSearchUrl({ account: accountSegment, q: keyword.trim() }));
	}

	function selectHashtag(hashtag: { hashtag: string; searchContent: string }): void {
		const next = hashtag.searchContent.trim();
		if (!next) return;
		suggestionsPanel?.recordKeyword(next);
		query = next;
		suggestionsOpen = false;
		navigateToSearch(buildSearchUrl({ account: accountSegment, q: next }));
	}

	function selectAccount(profile: SearchUiProfile): void {
		showAccountMenu = false;
		navigateToSearch(
			buildSearchUrl({
				account: searchAccountSegment(profile.key),
				q: searchQuerySegment,
				tab: search.selectedTabId,
				filter: search.selectedFilterId,
			}),
		);
	}

	function selectTab(tabId: string): void {
		search.selectTab(tabId);
		const nextRoute = withSearchTab(
			{
				account: accountSegment,
				q: searchQuerySegment,
				tab: search.selectedTabId,
				filter: search.selectedFilterId,
			},
			tabId,
		);
		prevUrlTab = nextRoute.tab ?? null;
		prevUrlFilter = nextRoute.filter ?? null;
		navigateToSearch(buildSearchUrl(nextRoute));
	}

	function selectFilter(filterId: string): void {
		search.selectFilter(filterId);
		prevUrlTab = search.selectedTabId ?? null;
		prevUrlFilter = filterId;
		navigateToSearch(
			buildSearchUrl({
				account: accountSegment,
				q: searchQuerySegment,
				tab: search.selectedTabId,
				filter: filterId,
			}),
		);
	}

	function handleWindowPointerDown(event: PointerEvent): void {
		if (!suggestionsOpen || !searchShellEl) return;
		if (event.target instanceof Node && searchShellEl.contains(event.target)) return;
		suggestionsOpen = false;
	}

	function handleSearchKeydown(event: KeyboardEvent): void {
		if (suggestionsOpen && event.key === 'Escape') {
			suggestionsOpen = false;
		}
	}

	function pagingIndexes<T>(state: PagingState<T>): number[] {
		if (state.type !== 'Success') return [];
		return Array.from({ length: state.itemCount }, (_, index) => index);
	}

	function requestPagingItem(channel: 'users' | 'hashtags', index: number): void {
		const state = channel === 'users' ? search.selectedUsers : search.selectedHashtags;
		const seen = channel === 'users' ? requestedUsersIndexes : requestedHashtagsIndexes;
		if (state.type !== 'Success' || seen.has(index)) return;
		seen.add(index);
		state.get(index);
	}

	function loadWhenVisible(node: HTMLElement, params: { channel: 'users' | 'hashtags'; index: number }) {
		let current = params;
		let observer: IntersectionObserver | null = null;
		const request = () => requestPagingItem(current.channel, current.index);

		if (typeof IntersectionObserver === 'undefined') {
			queueMicrotask(request);
			return {
				update(next: { channel: 'users' | 'hashtags'; index: number }) {
					current = next;
					queueMicrotask(request);
				},
			};
		}

		observer = new IntersectionObserver((entries) => {
			if (entries.some((entry) => entry.isIntersecting)) request();
		});
		observer.observe(node);

		return {
			update(next: { channel: 'users' | 'hashtags'; index: number }) {
				current = next;
			},
			destroy() {
				observer?.disconnect();
			},
		};
	}
</script>

<svelte:window onpointerdown={handleWindowPointerDown} onkeydown={handleSearchKeydown} />

<div class="search-page">
	<AppTopBar zIndex="z-30">
		{#snippet start()}
			<AppBackButton iconSize={14} />
			<form
				bind:this={searchShellEl}
				class="search-shell"
				role="search"
				onsubmit={(event) => {
					event.preventDefault();
					submitSearch();
				}}
			>
				<label class="input input-bordered input-sm search-input rounded-box">
					<FaIcon name="Search" size={14} />
					<input
						bind:value={query}
						type="search"
						placeholder={m.discoverSearchPlaceholder()}
						aria-label={m.discoverSearchPlaceholder()}
						onfocus={() => {
							suggestionsOpen = true;
						}}
						oninput={() => {
							suggestionsOpen = true;
						}}
					/>
				</label>
				{#if query}
					<button
						class="btn btn-ghost btn-square btn-sm rounded-box"
						type="button"
						aria-label={m.discoverClearSearch()}
						title={m.discoverClearSearch()}
						onclick={clearSearch}
					>
						<FaIcon name="Close" size={14} />
					</button>
				{/if}
				<SearchSuggestionsPanel
					bind:this={suggestionsPanel}
					accountType={search.selectedAccountType}
					{query}
					open={suggestionsOpen}
					canSearch={!search.isSearchUnavailable}
					onSelectKeyword={selectSuggestedKeyword}
					onSelectHashtag={selectHashtag}
					onClose={() => {
						suggestionsOpen = false;
					}}
				/>
			</form>
		{/snippet}

		{#snippet end()}
			{#if search.selectedAccount}
				<div class="dropdown dropdown-end account-dropdown">
					<button
						class="btn btn-ghost btn-square btn-sm rounded-box"
						type="button"
						aria-label={search.selectedAccount.handle.display}
						onclick={() => {
							showAccountMenu = !showAccountMenu;
						}}
					>
						<img class="account-avatar" src={search.selectedAccount.avatar?.url} alt="" />
					</button>
					{#if showAccountMenu && hasMultipleAccounts}
						<ul class="menu dropdown-content z-20 mt-2 w-64 rounded-box border border-base-300 bg-base-100 p-2 shadow-lg">
							{#each accounts as account (account.key.host + ':' + account.key.id)}
								<li>
									<button type="button" onclick={() => selectAccount(account)}>
										<img class="menu-avatar" src={account.avatar?.url} alt="" />
										<span>{account.handle.display}</span>
									</button>
								</li>
							{/each}
						</ul>
					{/if}
				</div>
			{/if}
		{/snippet}

		{#snippet bottom()}
			{#if refreshing}
				<progress class="progress progress-primary block h-0.5 w-full"></progress>
			{/if}
		{/snippet}
	</AppTopBar>

	{#if hasQuery && requestedAccount !== null && showTabBar}
		<div class="sticky top-14 z-10 flex min-w-0 items-center gap-2 border-b border-base-300 bg-base-100 px-3">
			{#if search.tabs.length > 1}
				<div
					class="tabs tabs-border min-w-0 flex-1 flex-nowrap overflow-x-auto"
					role="tablist"
					aria-label={m.searchTabsAriaLabel()}
				>
					{#each search.tabs as tab (tab.id)}
						<button
							class="tab min-h-11 whitespace-nowrap"
							class:tab-active={search.selectedTabId === tab.id}
							type="button"
							role="tab"
							aria-selected={search.selectedTabId === tab.id}
							onclick={() => selectTab(tab.id)}
						>
							{localizedUiText(tab.title)}
						</button>
					{/each}
				</div>
			{/if}
			{#if showFilterDropdown}
				<select
					class="select select-sm my-2 ml-auto w-auto max-w-44 shrink-0"
					aria-label={m.searchFilterAriaLabel()}
					value={search.selectedFilterId ?? ''}
					onchange={(event) => selectFilter(event.currentTarget.value)}
				>
					{#each search.selectedTabFilters as option (option.id)}
						<option value={option.id}>{localizedUiText(option.title)}</option>
					{/each}
				</select>
			{/if}
		</div>
	{/if}

	<section class="search-content">
		{#if hasMultipleAccounts}
			<div class="account-chips">
				{#each accounts as account (account.key.host + ':' + account.key.id)}
					<button
						class:btn-primary={search.selectedAccount?.key.id === account.key.id && search.selectedAccount?.key.host === account.key.host}
						class:btn-outline={search.selectedAccount?.key.id !== account.key.id || search.selectedAccount?.key.host !== account.key.host}
						class="btn btn-sm rounded-box"
						type="button"
						onclick={() => selectAccount(account)}
					>
						<img class="chip-avatar" src={account.avatar?.url} alt="" />
						<span>{account.handle.display}</span>
					</button>
				{/each}
			</div>
		{/if}

		{#if hasQuery}
			{#if requestedAccount === null && search.defaultAccountType.type === 'Error'}
				<div class="alert alert-error rounded-box">
					<span>{search.defaultAccountType.message ?? m.timelineUnableToLoadTimeline()}</span>
				</div>
			{:else if requestedAccount === null}
				<div class="flex justify-center py-8">
					<span class="loading loading-spinner" aria-label={m.searchTitle()}></span>
				</div>
			{:else if search.isSearchUnavailable || search.isSelectedTabEmpty}
				<p class="py-10 text-center text-base-content/60">
					{search.isSearchUnavailable ? m.searchUnavailable() : m.searchNoResults()}
				</p>
			{:else if search.selectedTabKind === 'Gallery'}
				{#key JSON.stringify([search.selectedTabId, search.selectedFilterId])}
					<SearchGalleryGrid
						listState={search.selectedTimeline as unknown as TimelinePagingState<UiTimelineV2>}
					/>
				{/key}
			{:else if search.selectedTabKind === 'Users'}
				<div class="users-list">
					{#if search.selectedUsers.type === 'Loading'}
						{#each Array.from({ length: 6 }) as _, index (index)}
							<div class="user-result-card card rounded-box border border-base-300 bg-base-100">
								{@render UserSkeleton()}
							</div>
						{/each}
					{:else if search.selectedUsers.type === 'Error'}
						<div class="alert alert-error rounded-box">
							<span>{search.selectedUsers.message ?? m.timelineUnableToLoadTimeline()}</span>
						</div>
					{:else if search.selectedUsers.type === 'Success'}
						{#each userIndexes as index (index)}
							{@const user = search.selectedUsers.peek(index)}
							<div
								class="user-result-card card rounded-box border border-base-300 bg-base-100"
								use:loadWhenVisible={{ channel: 'users', index }}
							>
								{#if user}
									<UserDisplay
										user={user as unknown as TimelineUiProfile}
										variant="standalone"
										onselect={() => search.recordSelectedUserByKey(user.key)}
									/>
									{#if user.description && !user.description.isEmpty}
										<div class="user-result-bio">
											<RichText
												text={user.description as unknown as TimelineUiRichText}
												maxLines={2}
											/>
										</div>
									{/if}
								{:else}
									{@render UserSkeleton()}
								{/if}
							</div>
						{/each}

						{#if search.selectedUsers.appendState.type === 'Loading'}
							<progress class="progress progress-primary block h-0.5 w-full"></progress>
						{:else if search.selectedUsers.appendState.type === 'Error'}
							<div class="alert alert-error rounded-box">
								<span>{search.selectedUsers.appendState.message ?? m.timelineUnableToLoadMorePosts()}</span>
								<button class="btn btn-sm" type="button" onclick={() => search.selectedUsers.type === 'Success' && search.selectedUsers.retry()}>
									{m.actionRetry()}
								</button>
							</div>
						{:else if search.selectedUsers.appendState.endOfPaginationReached && search.selectedUsers.itemCount > 0}
							<div class="list-end">{m.timelineNoMorePosts()}</div>
						{/if}
					{/if}
				</div>
			{:else if search.selectedTabKind === 'Hashtags'}
				<div class="hashtags-list">
					{#if search.selectedHashtags.type === 'Loading'}
						{#each Array.from({ length: 8 }) as _, index (index)}
							<div class="hashtag-row card rounded-box border border-base-300 bg-base-100 p-3">
								<div class="skeleton h-4 w-40"></div>
								<div class="skeleton mt-2 h-3 w-28"></div>
							</div>
						{/each}
					{:else if search.selectedHashtags.type === 'Error'}
						<div class="alert alert-error rounded-box">
							<span>{search.selectedHashtags.message ?? m.timelineUnableToLoadTimeline()}</span>
						</div>
					{:else if search.selectedHashtags.type === 'Success'}
						{#each hashtagIndexes as index (index)}
							{@const hashtag = search.selectedHashtags.peek(index)}
							{@const desc = hashtag ? distinctHashtagDescription(hashtag) : null}
							<div use:loadWhenVisible={{ channel: 'hashtags', index }}>
								{#if hashtag}
									<button
										class="hashtag-result-card card rounded-box border border-base-300 bg-base-100"
										type="button"
										onclick={() => selectHashtag(hashtag)}
									>
										<span class="hashtag-result-icon" aria-hidden="true">
											<FaIcon name="Search" size={14} />
										</span>
										<span class="hashtag-result-copy">
											<span class="hashtag-result-title">{hashtag.hashtag}</span>
											{#if desc}
												<span class="hashtag-result-subtitle">{desc}</span>
											{/if}
										</span>
									</button>
								{:else}
									<div class="hashtag-row card rounded-box border border-base-300 bg-base-100 p-3">
										<div class="skeleton h-4 w-36"></div>
									</div>
								{/if}
							</div>
						{/each}

						{#if search.selectedHashtags.appendState.type === 'Loading'}
							<progress class="progress progress-primary block h-0.5 w-full"></progress>
						{:else if search.selectedHashtags.appendState.type === 'Error'}
							<div class="alert alert-error rounded-box">
								<span>{search.selectedHashtags.appendState.message ?? m.timelineUnableToLoadMorePosts()}</span>
								<button class="btn btn-sm" type="button" onclick={() => search.selectedHashtags.type === 'Success' && search.selectedHashtags.retry()}>
									{m.actionRetry()}
								</button>
							</div>
						{:else if search.selectedHashtags.appendState.endOfPaginationReached && search.selectedHashtags.itemCount > 0}
							<div class="list-end">{m.timelineNoMorePosts()}</div>
						{/if}
					{/if}
				</div>
			{:else}
				{#key JSON.stringify([search.selectedTabId, search.selectedFilterId])}
					<TimelineList
						listState={search.selectedTimeline as unknown as TimelinePagingState<UiTimelineV2>}
					/>
				{/key}
			{/if}
		{/if}
	</section>
</div>

{#snippet UserSkeleton()}
	<div class="user-skeleton">
		<div class="skeleton h-11 w-11 rounded-full"></div>
		<div class="grid min-w-0 flex-1 gap-2">
			<div class="skeleton h-4 w-32"></div>
			<div class="skeleton h-3 w-24"></div>
		</div>
	</div>
{/snippet}

<style>
	.search-page {
		display: grid;
		min-height: 100vh;
		min-width: 0;
		grid-template-rows: auto auto minmax(0, 1fr);
		background: var(--color-base-200);
	}

	.search-shell {
		position: relative;
		display: flex;
		width: 100%;
		min-width: 0;
		align-items: center;
		gap: 0.4rem;
	}

	.search-input {
		flex: 1 1 auto;
		min-width: 0;
	}

	.search-input input {
		min-width: 0;
	}

	.account-avatar,
	.menu-avatar,
	.chip-avatar {
		flex: 0 0 auto;
		border-radius: 999px;
		object-fit: cover;
		background: var(--color-base-300);
	}

	.account-avatar {
		width: 1.8rem;
		height: 1.8rem;
	}

	.menu-avatar,
	.chip-avatar {
		width: 1.25rem;
		height: 1.25rem;
	}

	.search-content {
		display: grid;
		align-content: start;
		min-width: 0;
		gap: 0.75rem;
		padding: 0.75rem;
	}

	.account-chips {
		display: flex;
		min-width: 0;
		gap: 0.5rem;
		overflow-x: auto;
		padding-bottom: 0.1rem;
		scrollbar-width: none;
	}

	.account-chips::-webkit-scrollbar {
		display: none;
	}

	.account-chips .btn {
		flex: 0 0 auto;
		max-width: 13rem;
	}

	.account-chips .btn span {
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.users-list,
	.hashtags-list {
		display: grid;
		min-width: 0;
		gap: 0.5rem;
	}

	.user-result-card {
		min-width: 0;
		overflow: hidden;
	}

	.user-result-bio {
		padding: 0 1rem 0.65rem 4.25rem;
		font-size: 0.84rem;
		line-height: 1.38;
		color: color-mix(in oklab, var(--color-base-content) 75%, transparent);
	}

	.user-skeleton {
		display: flex;
		align-items: center;
		gap: 0.6rem;
		min-height: 3.75rem;
		padding: 0.6rem 1rem;
	}

	.hashtag-result-card {
		display: flex;
		width: 100%;
		min-width: 0;
		flex-direction: row;
		align-items: center;
		gap: 0.65rem;
		padding: 0.75rem 1rem;
		text-align: left;
		cursor: pointer;
		transition: border-color 120ms ease;
	}

	.hashtag-result-card:hover,
	.hashtag-result-card:focus-visible {
		border-color: color-mix(in oklab, var(--color-primary) 45%, var(--color-base-300));
		outline: none;
	}

	.hashtag-result-icon {
		display: grid;
		width: 2rem;
		height: 2rem;
		flex: 0 0 auto;
		place-items: center;
		border-radius: 999px;
		background: color-mix(in oklab, var(--color-primary) 12%, var(--color-base-200));
		color: var(--color-primary);
	}

	.hashtag-result-copy {
		display: grid;
		min-width: 0;
		flex: 1 1 auto;
		gap: 0.1rem;
	}

	.hashtag-result-title {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 0.94rem;
		font-weight: 600;
	}

	.hashtag-result-subtitle {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 0.78rem;
		color: color-mix(in oklab, var(--color-base-content) 60%, transparent);
	}

	.list-end {
		padding: 0.5rem;
		text-align: center;
		font-size: 0.85rem;
		color: color-mix(in oklab, var(--color-base-content) 56%, transparent);
	}

	:global(.search-page .timeline-list.card-mode),
	:global(.search-page .card-mode .timeline-list-body),
	:global(.search-page .timeline-loading-placeholder-list.card-mode),
	:global(.search-page .card-mode .timeline-placeholder-body) {
		background: transparent;
	}

	:global(.search-page .card-mode .timeline-list-body),
	:global(.search-page .card-mode .timeline-placeholder-body) {
		padding: 0;
	}

	@media (max-width: 820px) {
		.account-chips {
			display: none;
		}

		.user-result-bio {
			padding-left: 0.85rem;
		}
	}
</style>
