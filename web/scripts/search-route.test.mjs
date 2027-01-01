import assert from 'node:assert/strict';
import test from 'node:test';
import { distinctHashtagDescription } from '../src/lib/components/search/hashtagDescription.ts';
import {
	buildSearchUrl,
	parseSearchRoute,
	resolveSearchUrlSync,
	withSearchTab,
} from '../src/lib/deeplink/searchRoute.ts';

test('buildSearchUrl omits empty params and returns /search when all are blank', () => {
	assert.equal(buildSearchUrl({}), '/search');
	assert.equal(
		buildSearchUrl({ account: '', q: '   ', tab: '', filter: null }),
		'/search',
	);
	assert.equal(
		buildSearchUrl({ account: 'guest', q: 'cats', tab: '', filter: undefined }),
		'/search?account=guest&q=cats',
	);
});

test('buildSearchUrl and parseSearchRoute round-trip account, q, tab, and filter', () => {
	const input = {
		account: 'guest-plugin@Pixiv@pixiv.net',
		q: '初音ミク #art',
		tab: 'illustrations',
		filter: 'popular_d',
	};
	const url = buildSearchUrl(input);
	assert.ok(url.startsWith('/search?'));
	const parsed = parseSearchRoute(new URLSearchParams(url.slice('/search?'.length)));
	assert.deepEqual(parsed, input);
});

test('withSearchTab resets filter when switching tabs and keeps it when selecting the active tab', () => {
	const current = {
		account: 'me@mastodon.social',
		q: 'svelte',
		tab: 'posts',
		filter: 'latest',
	};

	const unchanged = withSearchTab(current, 'posts');
	assert.equal(
		buildSearchUrl(unchanged),
		'/search?account=me%40mastodon.social&q=svelte&tab=posts&filter=latest',
	);

	const switched = withSearchTab(current, 'users');
	assert.deepEqual(switched, {
		account: 'me@mastodon.social',
		q: 'svelte',
		tab: 'users',
		filter: null,
	});
	assert.equal(
		buildSearchUrl(switched),
		'/search?account=me%40mastodon.social&q=svelte&tab=users',
	);
});

test('resolveSearchUrlSync resets tab and filter when navigating back to URL omitting tab or filter', () => {
	// Navigating back from ?tab=users to URL with no tab parameter resets to default tab ('posts').
	const backToDefaultTabStep1 = resolveSearchUrlSync({
		urlTab: null,
		urlFilter: null,
		prevUrlTab: 'users',
		prevUrlFilter: null,
		tabIds: ['posts', 'users', 'hashtags'],
		selectedTabId: 'users',
		filterIds: [],
		selectedFilterId: null,
	});
	assert.deepEqual(backToDefaultTabStep1, {
		nextPrevUrlTab: 'users',
		nextPrevUrlFilter: null,
		selectTabId: 'posts',
		selectFilterId: null,
	});

	// Once presenter updates selectedTabId to 'posts', prevUrlTab advances to null.
	const backToDefaultTabStep2 = resolveSearchUrlSync({
		urlTab: null,
		urlFilter: null,
		prevUrlTab: 'users',
		prevUrlFilter: null,
		tabIds: ['posts', 'users', 'hashtags'],
		selectedTabId: 'posts',
		filterIds: ['top', 'latest'],
		selectedFilterId: 'top',
		defaultFilterId: 'top',
	});
	assert.deepEqual(backToDefaultTabStep2, {
		nextPrevUrlTab: null,
		nextPrevUrlFilter: null,
		selectTabId: null,
		selectFilterId: null,
	});

	// Navigating back from ?tab=posts&filter=latest to URL omitting filter resets to tab default filter.
	const backToDefaultFilter = resolveSearchUrlSync({
		urlTab: null,
		urlFilter: null,
		prevUrlTab: 'posts',
		prevUrlFilter: 'latest',
		tabIds: ['posts', 'users'],
		selectedTabId: 'posts',
		filterIds: ['popular', 'date_desc', 'latest'],
		selectedFilterId: 'latest',
		defaultFilterId: 'date_desc',
	});
	assert.deepEqual(backToDefaultFilter, {
		nextPrevUrlTab: null,
		nextPrevUrlFilter: null,
		selectTabId: null,
		selectFilterId: 'date_desc',
	});
});

test('resolveSearchUrlSync waits for tab switch before applying filter on back navigation', () => {
	const step1 = resolveSearchUrlSync({
		urlTab: 'posts',
		urlFilter: 'latest',
		prevUrlTab: 'users',
		prevUrlFilter: null,
		tabIds: ['posts', 'users'],
		selectedTabId: 'users',
		filterIds: [],
		selectedFilterId: null,
	});
	assert.deepEqual(step1, {
		nextPrevUrlTab: 'users',
		nextPrevUrlFilter: null,
		selectTabId: 'posts',
		selectFilterId: null,
	});

	const step2 = resolveSearchUrlSync({
		urlTab: 'posts',
		urlFilter: 'latest',
		prevUrlTab: 'users',
		prevUrlFilter: null,
		tabIds: ['posts', 'users'],
		selectedTabId: 'posts',
		filterIds: ['top', 'latest'],
		selectedFilterId: 'top',
	});
	assert.deepEqual(step2, {
		nextPrevUrlTab: 'posts',
		nextPrevUrlFilter: 'latest',
		selectTabId: null,
		selectFilterId: 'latest',
	});
});

test('distinctHashtagDescription omits blank and case-insensitive duplicate variants', () => {
	assert.equal(distinctHashtagDescription({ hashtag: '#Art', description: null, searchContent: '#Art' }), null);
	assert.equal(distinctHashtagDescription({ hashtag: '#Art', description: '   ', searchContent: '#Art' }), null);
	assert.equal(distinctHashtagDescription({ hashtag: '#Art', description: '#art', searchContent: 'art' }), null);
	assert.equal(distinctHashtagDescription({ hashtag: '#Art', description: 'ART', searchContent: '#Art' }), null);
	assert.equal(distinctHashtagDescription({ hashtag: '#Art', description: '  艺术  ', searchContent: '#Art' }), '艺术');
});
