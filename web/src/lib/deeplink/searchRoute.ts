export type SearchRouteParams = {
	account?: string | null;
	q?: string | null;
	tab?: string | null;
	filter?: string | null;
};

export function parseSearchRoute(searchParams: Pick<URLSearchParams, 'get'>): SearchRouteParams {
	return {
		account: normalizeParam(searchParams.get('account')),
		q: normalizeParam(searchParams.get('q')),
		tab: normalizeParam(searchParams.get('tab')),
		filter: normalizeParam(searchParams.get('filter')),
	};
}

export function buildSearchUrl(params: SearchRouteParams): string {
	const searchParams = new URLSearchParams();
	const account = normalizeParam(params.account);
	const q = normalizeParam(params.q);
	const tab = normalizeParam(params.tab);
	const filter = normalizeParam(params.filter);

	if (account) searchParams.set('account', account);
	if (q) searchParams.set('q', q);
	if (tab) searchParams.set('tab', tab);
	if (filter) searchParams.set('filter', filter);

	const queryString = searchParams.toString();
	return queryString ? `/search?${queryString}` : '/search';
}

export function withSearchTab(current: SearchRouteParams, nextTab: string): SearchRouteParams {
	const tab = normalizeParam(nextTab);
	return {
		...current,
		tab,
		filter: current.tab === tab ? normalizeParam(current.filter) : null,
	};
}

export type SearchUrlSyncInput = {
	urlTab: string | null;
	urlFilter: string | null;
	prevUrlTab: string | null;
	prevUrlFilter: string | null;
	tabIds: readonly string[];
	selectedTabId: string | null;
	filterIds: readonly string[];
	selectedFilterId: string | null;
	defaultFilterId?: string | null;
};

export type SearchUrlSyncResult = {
	nextPrevUrlTab: string | null;
	nextPrevUrlFilter: string | null;
	selectTabId: string | null;
	selectFilterId: string | null;
};

export function resolveSearchUrlSync(input: SearchUrlSyncInput): SearchUrlSyncResult {
	const {
		urlTab,
		urlFilter,
		prevUrlTab,
		prevUrlFilter,
		tabIds,
		selectedTabId,
		filterIds,
		selectedFilterId,
		defaultFilterId = null,
	} = input;

	if (tabIds.length === 0) {
		return {
			nextPrevUrlTab: prevUrlTab,
			nextPrevUrlFilter: prevUrlFilter,
			selectTabId: null,
			selectFilterId: null,
		};
	}

	const defaultTabId = tabIds[0] ?? null;
	const targetTabId = urlTab !== null && tabIds.includes(urlTab) ? urlTab : defaultTabId;

	if (urlTab !== prevUrlTab && targetTabId !== null && selectedTabId !== targetTabId) {
		return {
			nextPrevUrlTab: prevUrlTab,
			nextPrevUrlFilter: prevUrlFilter,
			selectTabId: targetTabId,
			selectFilterId: null,
		};
	}

	const nextPrevUrlTab = urlTab;

	// Wait until the active tab matches targetTabId before applying urlFilter.
	if (targetTabId !== null && selectedTabId !== targetTabId) {
		return {
			nextPrevUrlTab,
			nextPrevUrlFilter: prevUrlFilter,
			selectTabId: null,
			selectFilterId: null,
		};
	}

	if (urlFilter !== prevUrlFilter) {
		const fallbackFilterId =
			defaultFilterId !== null && filterIds.includes(defaultFilterId)
				? defaultFilterId
				: (filterIds[0] ?? null);
		const targetFilterId =
			urlFilter !== null && filterIds.includes(urlFilter) ? urlFilter : fallbackFilterId;
		return {
			nextPrevUrlTab,
			nextPrevUrlFilter: urlFilter,
			selectTabId: null,
			selectFilterId:
				targetFilterId !== null && targetFilterId !== selectedFilterId ? targetFilterId : null,
		};
	}

	return {
		nextPrevUrlTab,
		nextPrevUrlFilter: prevUrlFilter,
		selectTabId: null,
		selectFilterId: null,
	};
}

function normalizeParam(value: string | null | undefined): string | null {
	if (value === null || value === undefined) return null;
	const trimmed = value.trim();
	return trimmed.length > 0 ? trimmed : null;
}
