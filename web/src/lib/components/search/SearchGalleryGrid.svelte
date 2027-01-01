<script lang="ts">
	import FaIcon from '$lib/components/FaIcon.svelte';
	import RichText from '$lib/components/RichText.svelte';
	import {
		resolveGalleryPostTexts,
		shouldShowGalleryContent,
	} from './galleryContentUtils';
	import { useDeepLink } from '$lib/deeplink/deepLink.svelte';
	import { useEnvironmentSettings } from '$lib/environment/environmentSettings.svelte';
	import { m } from '$lib/paraglide/messages.js';
	import {
		defaultTimelineAppearance,
		initials,
		mediaPreview,
		postKey,
		shouldIgnorePostContainerClick,
	} from '$lib/components/UiTimeline/post/postUtils';
	import type {
		PagingState,
		UiMedia,
		UiTimelineV2,
		UiTimelineV2Post,
	} from '@flare/web-presenters/timeline.svelte';

	let {
		listState,
		onRetry,
	}: {
		listState: PagingState<UiTimelineV2>;
		onRetry?: () => void;
	} = $props();

	const environmentSettings = useEnvironmentSettings();
	const deepLink = useDeepLink();
	const timelineAppearanceState = $derived(environmentSettings.timelineAppearance());
	const appSettingsState = $derived(environmentSettings.appSettings());
	const showOriginalWithTranslation = $derived(
		appSettingsState.type === 'Success'
			? appSettingsState.data.translateConfig.showOriginalWithTranslation
			: false,
	);
	const appearance = $derived(
		timelineAppearanceState.type === 'Success'
			? timelineAppearanceState.data
			: defaultTimelineAppearance,
	);
	const itemIndexes = $derived(
		listState.type === 'Success'
			? Array.from({ length: listState.itemCount }, (_, index) => index)
			: [],
	);

	let revealedKeys = $state<Record<string, boolean>>({});
	let requestedListKey = '';
	let requestedVisibleIndexes = new Set<number>();

	$effect(() => {
		const key = listState.type === 'Success' ? `success:${listState.itemCount}` : listState.type;
		if (key === requestedListKey) return;

		requestedListKey = key;
		requestedVisibleIndexes = new Set<number>();
	});

	function requestItem(index: number) {
		if (listState.type !== 'Success' || requestedVisibleIndexes.has(index)) {
			return;
		}
		requestedVisibleIndexes.add(index);
		listState.get(index);
	}

	function loadWhenVisible(node: HTMLElement, index: number) {
		let currentIndex = index;
		let observer: IntersectionObserver | null = null;

		if (typeof IntersectionObserver === 'undefined') {
			queueMicrotask(() => requestItem(currentIndex));
			return {
				update(nextIndex: number) {
					currentIndex = nextIndex;
					queueMicrotask(() => requestItem(currentIndex));
				},
			};
		}

		observer = new IntersectionObserver(
			(entries) => {
				if (entries.some((entry) => entry.isIntersecting)) {
					requestItem(currentIndex);
				}
			},
			{ root: null, threshold: 0 },
		);
		observer.observe(node);

		return {
			update(nextIndex: number) {
				currentIndex = nextIndex;
			},
			destroy() {
				observer?.disconnect();
			},
		};
	}

	function displayPost(item: UiTimelineV2): UiTimelineV2Post | null {
		if (item.type === 'Post') {
			return item as unknown as UiTimelineV2Post;
		}
		if (item.type === 'TimelinePostItem') {
			return item.presentation.repost ?? item.post;
		}
		return null;
	}

	function coverAspectRatio(media: UiMedia): string {
		if (media.type === 'Audio') return '1 / 1';
		if (media.width > 0 && media.height > 0) {
			const clamped = Math.max(0.6, Math.min(1.8, media.width / media.height));
			return `${clamped}`;
		}
		return '4 / 3';
	}

	function openPost(post: UiTimelineV2Post, event: MouseEvent): void {
		if (!deepLink.canPerformClickEvent(post.clickEvent) || shouldIgnorePostContainerClick(event)) {
			return;
		}
		event.stopPropagation();
		deepLink.performClickEvent(post.clickEvent);
	}

	function openPostKeydown(post: UiTimelineV2Post, event: KeyboardEvent): void {
		if (
			!deepLink.canPerformClickEvent(post.clickEvent) ||
			event.defaultPrevented ||
			event.key !== 'Enter' ||
			event.target !== event.currentTarget
		) {
			return;
		}
		event.preventDefault();
		event.stopPropagation();
		deepLink.performClickEvent(post.clickEvent);
	}

	const placeholderAspectRatios = [0.78, 1.15, 0.95, 1.3, 0.85, 1.05, 0.72, 1.2];
	const placeholderAuthorWidths = ['55%', '45%', '65%', '50%', '60%', '48%', '62%', '52%'];
	const placeholderCaptionLines = [2, 1, 2, 2, 1, 2, 1, 2];
	const placeholderIndexes = Array.from({ length: 12 }, (_, index) => index);

	function placeholderAspectRatio(variant: number): number {
		return placeholderAspectRatios[((variant % placeholderAspectRatios.length) + placeholderAspectRatios.length) % placeholderAspectRatios.length];
	}

	function placeholderAuthorWidth(variant: number): string {
		return placeholderAuthorWidths[((variant % placeholderAuthorWidths.length) + placeholderAuthorWidths.length) % placeholderAuthorWidths.length];
	}

	function placeholderCaptionLineCount(variant: number): number {
		if (!appearance.showMedia) return 3;
		return placeholderCaptionLines[((variant % placeholderCaptionLines.length) + placeholderCaptionLines.length) % placeholderCaptionLines.length];
	}

	function revealSensitive(key: string, event: MouseEvent): void {
		event.stopPropagation();
		revealedKeys[key] = true;
	}
</script>

{#snippet skeletonCardContent(variant: number)}
	{@const showCaption = !appearance.showMedia || appearance.galleryContentDisplay === 'Show'}
	{@const captionLines = placeholderCaptionLineCount(variant)}
	{#if appearance.showMedia}
		<div
			class="skeleton w-full rounded-none"
			style={`aspect-ratio: ${placeholderAspectRatio(variant)};`}
		></div>
	{/if}
	{#if showCaption}
		<div
			class="gallery-caption-skeleton"
			class:text-only={!appearance.showMedia}
		>
			{#each Array.from({ length: captionLines }) as _, lineIndex (lineIndex)}
				<div
					class="skeleton gallery-caption-skeleton-line"
					style={`width: ${lineIndex === 0 ? '100%' : lineIndex === captionLines - 1 ? '68%' : '92%'};`}
				></div>
			{/each}
		</div>
	{/if}
	<div class="gallery-author">
		<div
			class="skeleton h-5 w-5 shrink-0"
			class:rounded-full={appearance.avatarShape !== 'SQUARE'}
			class:author-avatar-skeleton-square={appearance.avatarShape === 'SQUARE'}
		></div>
		<div
			class="skeleton h-3.5"
			style={`width: ${placeholderAuthorWidth(variant)};`}
		></div>
	</div>
{/snippet}

<div class="search-gallery">
	{#if listState.type === 'Loading'}
		<div class="gallery-columns" aria-busy="true">
			{#each placeholderIndexes as index (index)}
				<div class="gallery-card card rounded-box border border-base-300 bg-base-100">
					{@render skeletonCardContent(index)}
				</div>
			{/each}
		</div>
	{:else if listState.type === 'Error'}
		<div class="alert alert-error rounded-box">
			<span>{listState.message ?? m.timelineUnableToLoadTimeline()}</span>
			{#if onRetry}
				<button class="btn btn-sm" type="button" onclick={onRetry}>{m.actionRetry()}</button>
			{/if}
		</div>
	{:else if listState.type === 'Success'}
		<div class="gallery-columns">
			{#each itemIndexes as index (index)}
				{@const item = listState.peek(index)}
				{@const post = item ? displayPost(item) : null}
				{#if !item}
					<div
						class="gallery-card card rounded-box border border-base-300 bg-base-100"
						use:loadWhenVisible={index}
					>
						{@render skeletonCardContent(index)}
					</div>
				{:else if post}
					{@const key = postKey(post)}
					{@const cover = post.images[0] ?? null}
					{@const texts = resolveGalleryPostTexts(
						post,
						appearance.expandContentWarning,
						showOriginalWithTranslation,
					)}
					{@const isBilingual = texts.length > 1}
					{@const showCaption = shouldShowGalleryContent(
						appearance.galleryContentDisplay,
						post.preferredShowGalleryContent ?? false,
					)}
					{@const clickable = deepLink.canPerformClickEvent(post.clickEvent)}
					{@const hideSensitive =
						cover !== null &&
						appearance.showMedia &&
						post.sensitive &&
						!appearance.showSensitiveContent &&
						!revealedKeys[key]}
					<!-- svelte-ignore a11y_no_noninteractive_tabindex (Only clickable cards enter tab order.) -->
					<article
						class="gallery-card card rounded-box border border-base-300 bg-base-100"
						class:clickable
						role={clickable ? 'link' : undefined}
						tabindex={clickable ? 0 : undefined}
						use:loadWhenVisible={index}
						onclick={(event) => openPost(post, event)}
						onkeydown={(event) => openPostKeydown(post, event)}
					>
						{#if cover && appearance.showMedia}
							<div class="gallery-media" style={`aspect-ratio: ${coverAspectRatio(cover)};`}>
								<img
									class:blurred={hideSensitive}
									src={mediaPreview(cover)}
									alt={cover.description ?? ''}
									loading="lazy"
								/>
								{#if hideSensitive}
									<button
										class="btn btn-neutral btn-xs sensitive-overlay rounded-box"
										type="button"
										onclick={(event) => revealSensitive(key, event)}
									>
										{m.postSensitiveMedia()}
									</button>
								{/if}
								{#if post.images.length > 1}
									<span class="gallery-badge">
										<FaIcon name="Image" size={11} />
										<span>{post.images.length}</span>
									</span>
								{:else if cover.type === 'Video'}
									<span class="gallery-badge">
										<FaIcon name="Video" size={11} />
									</span>
								{:else if cover.type === 'Gif'}
									<span class="gallery-badge">{m.mediaGif()}</span>
								{/if}
							</div>
							{#if showCaption && texts.length > 0}
								<div class="gallery-caption" class:bilingual={isBilingual}>
									{#each texts as text, textIndex (textIndex)}
										{#if isBilingual && textIndex === 0}
											<div class="gallery-bilingual-original">
												<RichText {text} maxLines={2} />
											</div>
											<div class="gallery-bilingual-divider" aria-hidden="true"></div>
										{:else}
											<RichText {text} maxLines={2} />
										{/if}
									{/each}
								</div>
							{/if}
						{:else}
							<div class="gallery-text-fallback" class:bilingual={isBilingual}>
								{#each texts as text, textIndex (textIndex)}
									{#if isBilingual && textIndex === 0}
										<div class="gallery-bilingual-original">
											<RichText {text} maxLines={6} />
										</div>
										<div class="gallery-bilingual-divider" aria-hidden="true"></div>
									{:else}
										<RichText {text} maxLines={6} />
									{/if}
								{/each}
							</div>
						{/if}

						{#if post.user}
							<div class="gallery-author">
								<div
									class="author-avatar"
									class:square={appearance.avatarShape === 'SQUARE'}
									aria-hidden="true"
								>
									{#if post.user.avatar?.url}
										<img src={post.user.avatar.url} alt="" loading="lazy" />
									{:else}
										<span>{initials(post.user.name.innerText || post.user.handle.display)}</span>
									{/if}
								</div>
								<div class="author-name">
									<RichText text={post.user.name} className="gallery-author-name" maxLines={1} />
								</div>
							</div>
						{/if}
					</article>
				{:else}
					<div class="sr-only" use:loadWhenVisible={index}></div>
				{/if}
			{/each}
		</div>

		{#if listState.appendState.type === 'Loading'}
			<div class="gallery-footer">
				<progress class="progress progress-primary block h-0.5 w-full"></progress>
			</div>
		{:else if listState.appendState.type === 'Error'}
			<div class="gallery-footer">
				<div class="alert alert-error rounded-box">
					<span>{listState.appendState.message ?? m.timelineUnableToLoadMorePosts()}</span>
					<button class="btn btn-sm" type="button" onclick={() => listState.retry()}>
						{m.actionRetry()}
					</button>
				</div>
			</div>
		{:else if listState.appendState.endOfPaginationReached && listState.itemCount > 0}
			<div class="gallery-end">{m.timelineNoMorePosts()}</div>
		{/if}
	{/if}
</div>

<style>
	.search-gallery {
		display: grid;
		min-width: 0;
		gap: 0.75rem;
	}

	.gallery-columns {
		column-count: 4;
		column-gap: 0.75rem;
		min-width: 0;
	}

	.gallery-card {
		display: inline-flex;
		width: 100%;
		flex-direction: column;
		break-inside: avoid;
		margin-bottom: 0.75rem;
		overflow: hidden;
		text-align: left;
		transition: border-color 120ms ease, box-shadow 120ms ease;
	}

	.gallery-card.clickable {
		cursor: pointer;
	}

	.gallery-card.clickable:hover,
	.gallery-card.clickable:focus-visible {
		border-color: color-mix(in oklab, var(--color-primary) 45%, var(--color-base-300));
		box-shadow: 0 2px 10px color-mix(in oklab, var(--color-base-content) 8%, transparent);
		outline: none;
	}

	.gallery-media {
		position: relative;
		width: 100%;
		overflow: hidden;
		background: var(--color-base-300);
	}

	.gallery-media img {
		width: 100%;
		height: 100%;
		object-fit: cover;
		display: block;
	}

	.gallery-media img.blurred {
		filter: blur(18px);
		transform: scale(1.08);
	}

	.sensitive-overlay {
		position: absolute;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		max-width: calc(100% - 1rem);
	}

	.gallery-badge {
		position: absolute;
		right: 0.45rem;
		top: 0.45rem;
		display: inline-flex;
		align-items: center;
		gap: 0.25rem;
		border-radius: 999px;
		background: hsl(0 0% 0% / 0.65);
		color: white;
		font-size: 0.7rem;
		font-weight: 700;
		line-height: 1;
		padding: 0.25rem 0.45rem;
	}

	.gallery-caption {
		display: grid;
		gap: 0.25rem;
		padding: 0.5rem 0.6rem 0.1rem;
		font-size: 0.96rem;
		line-height: 1.5;
		color: var(--post-text-readable, color-mix(in oklab, var(--color-base-content) 90%, transparent));
	}

	.gallery-caption.bilingual,
	.gallery-text-fallback.bilingual {
		gap: 0.375rem;
	}

	.gallery-bilingual-original {
		font-size: 0.9rem;
		color: var(--post-text-muted, color-mix(in oklab, var(--color-base-content) 58%, transparent));
	}

	.gallery-bilingual-divider {
		width: 1.5rem;
		height: 1px;
		border-radius: 999px;
		background: color-mix(in oklab, var(--color-base-content) 24%, transparent);
	}

	.gallery-caption-skeleton {
		display: grid;
		gap: 0.4rem;
		padding: 0.5rem 0.6rem 0.1rem;
	}

	.gallery-caption-skeleton.text-only {
		padding: 0.75rem 0.6rem 0.25rem;
	}

	.gallery-caption-skeleton-line {
		height: 0.85rem;
		border-radius: 0.25rem;
	}

	.author-avatar-skeleton-square {
		border-radius: 0.35rem;
	}

	.gallery-text-fallback {
		display: grid;
		min-height: 6.5rem;
		align-content: start;
		background: color-mix(in oklab, var(--color-base-200) 55%, var(--color-base-100));
		padding: 0.75rem;
		font-size: 0.96rem;
		line-height: 1.5;
		color: var(--post-text-readable, color-mix(in oklab, var(--color-base-content) 90%, transparent));
	}

	.gallery-author {
		display: flex;
		min-width: 0;
		align-items: center;
		gap: 0.45rem;
		padding: 0.5rem 0.6rem;
	}

	.author-avatar {
		display: grid;
		width: 1.25rem;
		height: 1.25rem;
		flex: 0 0 auto;
		place-items: center;
		overflow: hidden;
		border-radius: 999px;
		background: color-mix(in oklab, var(--color-primary) 14%, var(--color-base-200));
		color: color-mix(in oklab, var(--color-base-content) 75%, transparent);
		font-size: 0.65rem;
		font-weight: 700;
	}

	.author-avatar.square {
		border-radius: 0.35rem;
	}

	.author-avatar img {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}

	.author-name {
		min-width: 0;
		flex: 1 1 auto;
		font-size: 0.82rem;
		font-weight: 400;
		color: var(--post-text-muted, color-mix(in oklab, var(--color-base-content) 58%, transparent));
	}

	.author-name :global(.gallery-author-name),
	.author-name :global(.gallery-author-name p),
	.author-name :global(.gallery-author-name .rt-block) {
		display: inline;
		margin: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.gallery-footer {
		padding: 0.25rem 0;
	}

	.gallery-end {
		padding: 0.5rem;
		text-align: center;
		font-size: 0.85rem;
		color: color-mix(in oklab, var(--color-base-content) 56%, transparent);
	}

	@media (max-width: 1080px) {
		.gallery-columns {
			column-count: 3;
		}
	}

	@media (max-width: 720px) {
		.gallery-columns {
			column-count: 2;
			column-gap: 0.5rem;
		}

		.gallery-card {
			margin-bottom: 0.5rem;
		}
	}
</style>
