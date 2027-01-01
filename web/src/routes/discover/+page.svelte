<script lang="ts">
	import { accountSegment } from '$lib/deeplink/accountRoute';
	import { buildSearchUrl } from '$lib/deeplink/searchRoute';
	import { goto } from '$app/navigation';
	import AppTopBar from '$lib/components/AppTopBar.svelte';
	import DiscoverSection from '$lib/components/discover/DiscoverSection.svelte';
	import FaIcon from '$lib/components/FaIcon.svelte';
	import SearchSuggestionsPanel from '$lib/components/search/SearchSuggestionsPanel.svelte';
	import { distinctHashtagDescription } from '$lib/components/search/hashtagDescription';
	import TimelineList from '$lib/components/UiTimeline/TimelineList.svelte';
	import UserDisplay from '$lib/components/user/UserDisplay.svelte';
	import { m } from '$lib/paraglide/messages.js';
	import { useRetainedPresenter } from '$lib/presenter/presenterStore.svelte';
	import {
		createDiscoverPresenterController,
		type PagingState as DiscoverPagingState,
		type UiProfile as DiscoverUiProfile,
	} from '@flare/web-presenters/discover.svelte';
	import type {
		PagingState as TimelinePagingState,
		UiProfile as TimelineUiProfile,
		UiTimelineV2,
	} from '@flare/web-presenters/timeline.svelte';

	const discover = useRetainedPresenter(
		'discover',
		() => createDiscoverPresenterController(),
		{ ttlMs: Infinity },
	);

	let query = $state('');
	let pendingQuery = $state('');
	let showAccountMenu = $state(false);
	let suggestionsOpen = $state(false);
	let searchShellEl = $state<HTMLFormElement | null>(null);
	let suggestionsPanel = $state<SearchSuggestionsPanel | null>(null);
	const accounts = $derived(discover.accounts.type === 'Success' ? discover.accounts.data : []);
	const canSwitchAccount = $derived(discover.canSwitchAccount);

	$effect(() => {
		if (!pendingQuery || !discover.isAccountReady) return;
		const next = pendingQuery;
		pendingQuery = '';
		void goto(searchUrl(next));
	});

	function submitSearch(): void {
		const next = query.trim();
		if (!next) return;
		suggestionsPanel?.recordKeyword(next);
		suggestionsOpen = false;
		pendingQuery = next;
	}

	function clearSearch(): void {
		query = '';
		pendingQuery = '';
	}

	function selectAccount(profile: DiscoverUiProfile): void {
		discover.setAccountKey(profile.key);
		showAccountMenu = false;
	}

	function searchHashtag(hashtag: { hashtag: string; searchContent: string }): void {
		if (!discover.isAccountReady || !discover.canSearch) return;
		query = hashtag.searchContent;
		submitSearch();
	}

	function selectSuggestedKeyword(keyword: string): void {
		if (!discover.canSearch) return;
		query = keyword;
		suggestionsOpen = false;
		pendingQuery = keyword.trim();
	}

	function searchUrl(nextQuery: string): string {
		return buildSearchUrl({
			account: accountSegment(discover.selectedAccountType),
			q: nextQuery,
		});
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

	function indexes<T>(state: DiscoverPagingState<T>, limit: number): number[] {
		if (state.type !== 'Success') return [];
		return Array.from({ length: Math.min(state.itemCount, limit) }, (_, index) => index);
	}

	function requestItem<T>(state: DiscoverPagingState<T>, index: number): void {
		if (state.type !== 'Success') return;
		state.get(index);
	}

	function loadWhenVisible<T>(node: HTMLElement, params: { state: DiscoverPagingState<T>; index: number }) {
		let current = params;
		let observer: IntersectionObserver | null = null;

		const request = () => requestItem(current.state, current.index);

		if (typeof IntersectionObserver === 'undefined') {
			queueMicrotask(request);
			return {
				update(next: { state: DiscoverPagingState<T>; index: number }) {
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
			update(next: { state: DiscoverPagingState<T>; index: number }) {
				current = next;
			},
			destroy() {
				observer?.disconnect();
			},
		};
	}
</script>

<svelte:window onpointerdown={handleWindowPointerDown} onkeydown={handleSearchKeydown} />

<div class="discover-page">
	<AppTopBar zIndex="z-30">
		{#snippet start()}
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
					accountType={discover.selectedAccountType}
					{query}
					open={suggestionsOpen}
					canSearch={discover.canSearch}
					onSelectKeyword={selectSuggestedKeyword}
					onSelectHashtag={searchHashtag}
					onClose={() => {
						suggestionsOpen = false;
					}}
				/>
			</form>
		{/snippet}

		{#snippet end()}
			{#if discover.selectedAccount || canSwitchAccount}
				<div class="dropdown dropdown-end account-dropdown">
					<button
						class="btn btn-ghost btn-square btn-sm rounded-box"
						type="button"
						aria-label={discover.selectedAccount?.handle.display ?? m.homeTabDiscoverTitle()}
						onclick={() => {
							showAccountMenu = !showAccountMenu;
						}}
					>
						{#if discover.selectedAccount}
							<img class="account-avatar" src={discover.selectedAccount.avatar?.url} alt="" />
						{:else}
							<FaIcon name="Profile" size={20} />
						{/if}
					</button>
					{#if showAccountMenu && canSwitchAccount}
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
			{#if (discover.users.type === 'Success' && discover.users.isRefreshing) || (discover.hashtags.type === 'Success' && discover.hashtags.isRefreshing) || (discover.status.type === 'Success' && discover.status.isRefreshing)}
				<progress class="progress progress-primary block h-0.5 w-full"></progress>
			{/if}
		{/snippet}
	</AppTopBar>

	<section class="discover-content">
		{#if canSwitchAccount}
			<div class="account-chips">
				{#each accounts as account (account.key.host + ':' + account.key.id)}
					<button
						class:btn-primary={discover.selectedAccountKey?.id === account.key.id && discover.selectedAccountKey?.host === account.key.host}
						class:btn-outline={discover.selectedAccountKey?.id !== account.key.id || discover.selectedAccountKey?.host !== account.key.host}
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

		<DiscoverSection title={m.discoverUsers()} state={discover.users}>
			<div class="user-row">
				{#if discover.users.type === 'Loading'}
					{#each Array.from({ length: 4 }) as _, index (index)}
						<div class="user-card card rounded-box border border-base-300 bg-base-100">
							{@render UserSkeleton()}
						</div>
					{/each}
				{:else}
					{#each indexes(discover.users, 12) as index (index)}
						{@const user = discover.users.type === 'Success' ? discover.users.peek(index) : null}
						<div class="user-card card rounded-box border border-base-300 bg-base-100" use:loadWhenVisible={{ state: discover.users, index }}>
							{#if user}
								<UserDisplay user={user as unknown as TimelineUiProfile} variant="compact" />
							{:else}
								{@render UserSkeleton()}
							{/if}
						</div>
					{/each}
				{/if}
			</div>
		</DiscoverSection>

		<DiscoverSection title={m.discoverHashtags()} state={discover.hashtags}>
			<div class="hashtag-cloud">
				{#each indexes(discover.hashtags, 28) as index (index)}
					{@const hashtag = discover.hashtags.type === 'Success' ? discover.hashtags.peek(index) : null}
					{@const desc = hashtag ? distinctHashtagDescription(hashtag) : null}
					<button
						class="btn btn-outline btn-sm rounded-box hashtag-chip"
						class:has-subtitle={Boolean(desc)}
						type="button"
						disabled={!hashtag || !discover.canSearch}
						use:loadWhenVisible={{ state: discover.hashtags, index }}
						onclick={() => hashtag && searchHashtag(hashtag)}
					>
						<span class="hashtag-title">{hashtag?.hashtag ?? '#'}</span>
						{#if desc}
							<span class="hashtag-subtitle">{desc}</span>
						{/if}
					</button>
				{/each}
				{#if discover.hashtags.type === 'Loading'}
					{#each Array.from({ length: 8 }) as _, index (index)}
						<div class="skeleton h-8 w-24 rounded-box"></div>
					{/each}
				{/if}
			</div>
		</DiscoverSection>

		<DiscoverSection title={m.discoverStatus()} state={discover.status}>
			<TimelineList listState={discover.status as unknown as TimelinePagingState<UiTimelineV2>} />
		</DiscoverSection>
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
	.discover-page {
		display: grid;
		min-height: 100vh;
		min-width: 0;
		grid-template-rows: auto minmax(0, 1fr);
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

	.discover-content {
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

	.account-chips::-webkit-scrollbar,
	.user-row::-webkit-scrollbar {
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

	.user-row {
		display: grid;
		grid-auto-columns: minmax(15rem, 16rem);
		grid-auto-flow: column;
		gap: 0.5rem;
		overflow-x: auto;
		padding-bottom: 0.15rem;
		scrollbar-width: none;
	}

	.user-card {
		min-width: 0;
		overflow: hidden;
	}

	.user-skeleton {
		display: flex;
		align-items: center;
		gap: 0.6rem;
		min-height: 3.75rem;
		padding: 0.6rem 0.75rem;
	}

	.hashtag-cloud {
		display: flex;
		min-width: 0;
		flex-wrap: wrap;
		gap: 0.5rem;
	}

	.hashtag-chip {
		height: auto;
		min-height: 2rem;
		max-width: 100%;
		text-transform: none;
		padding-block: 0.35rem;
	}

	.hashtag-chip.has-subtitle {
		flex-direction: column;
		align-items: flex-start;
		gap: 0.08rem;
		line-height: 1.15;
		text-align: left;
	}

	.hashtag-title {
		max-width: 100%;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.hashtag-subtitle {
		max-width: 100%;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 0.68rem;
		font-weight: 400;
		opacity: 0.72;
	}

	:global(.discover-page .timeline-list.card-mode),
	:global(.discover-page .card-mode .timeline-list-body),
	:global(.discover-page .timeline-loading-placeholder-list.card-mode),
	:global(.discover-page .card-mode .timeline-placeholder-body) {
		background: transparent;
	}

	:global(.discover-page .card-mode .timeline-list-body),
	:global(.discover-page .card-mode .timeline-placeholder-body) {
		padding: 0;
	}

	@media (max-width: 820px) {
		.account-chips {
			display: none;
		}
	}
</style>
