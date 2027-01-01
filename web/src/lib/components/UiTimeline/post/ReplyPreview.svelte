<script lang="ts">
	import RichText from '$lib/components/RichText.svelte';
	import { useDeepLink } from '$lib/deeplink/deepLink.svelte';
	import type { TimelineAppearance } from '$lib/environment/environmentSettings.svelte';
	import { m } from '$lib/paraglide/messages.js';
	import type { UiTimelineV2TimelinePostItem } from '@flare/web-presenters/timeline.svelte';
	import { SvelteMap } from 'svelte/reactivity';
	import PostAvatar from './PostAvatar.svelte';
	import { postKey, shouldIgnorePostContainerClick } from './postUtils';

	let {
		preview,
		appearance,
		showOriginalWithTranslation,
		showMedia,
	}: {
		preview: NonNullable<UiTimelineV2TimelinePostItem['presentation']['replyPreview']>;
		appearance: TimelineAppearance;
		showOriginalWithTranslation: boolean;
		showMedia: boolean;
	} = $props();

	const deepLink = useDeepLink();
	let expanded = $state(false);
	const revealedWarnings = new SvelteMap<string, string>();
	const hasTarget = $derived(deepLink.canPerformClickEvent(preview.target));
	const canExpandInline = $derived(!hasTarget && preview.items.length > preview.collapsedItemCount);
	const isExpanded = $derived(expanded && canExpandInline);
	const items = $derived(isExpanded ? preview.items : preview.items.slice(0, preview.collapsedItemCount));
	const actionCount = $derived(hasTarget || preview.actionCount === preview.items.length ? preview.actionCount : null);
</script>

<div class="reply-preview" class:has-replies={items.length > 0}>
	{#each items as reply (postKey(reply))}
		{@const key = postKey(reply)}
		{@const clickable = deepLink.canPerformClickEvent(reply.clickEvent)}
		{@const translated = reply.translationDisplayState === 'Translated'}
		{@const warning = reply.contentWarning}
		{@const warnings = warning
			? translated && warning.translation
				? showOriginalWithTranslation ? [warning.original, warning.translation] : [warning.translation]
				: [warning.original]
			: []}
		{@const canRevealWarning = !appearance.expandContentWarning && warnings.some((text) => !text.isEmpty)}
		{@const readingContent = JSON.stringify([reply.content.original.raw, warning?.original.raw])}
		{@const warningRevealed = revealedWarnings.get(key) === readingContent}
		{@const bodyVisible = !canRevealWarning || warningRevealed}
		{@const contents = bodyVisible
			? translated && reply.content.translation
				? showOriginalWithTranslation
					? [reply.content.original, reply.content.translation]
					: [reply.content.translation]
				: [reply.content.original]
			: warnings}
		{@const thumbnail = bodyVisible && showMedia && appearance.showMedia &&
			(appearance.showSensitiveContent || !reply.sensitive)
			? reply.images.find((media) => media.type === 'Image' && (appearance.showSensitiveContent || !media.sensitive))
			: undefined}
		<!-- svelte-ignore a11y_no_noninteractive_tabindex (Only rows with a link role enter the tab order.) -->
		<div
			class="reply-row"
			class:clickable
			role={clickable ? 'link' : undefined}
			tabindex={clickable ? 0 : undefined}
			onclick={(event) => {
				if (!clickable || shouldIgnorePostContainerClick(event)) return;
				event.stopPropagation();
				deepLink.performClickEvent(reply.clickEvent);
			}}
			onkeydown={(event) => {
				if (!clickable || event.key !== 'Enter' || event.defaultPrevented || event.target !== event.currentTarget) return;
				event.preventDefault();
				event.stopPropagation();
				deepLink.performClickEvent(reply.clickEvent);
			}}
		>
			<div class="reply-text">
				{#if reply.user}
					{@const subtitle = reply.authorSubtitle}
					{@const hasSubtitle = subtitle.trim().length > 0}
					<div class="reply-author">
						<PostAvatar user={reply.user} placement="reply" avatarShape={appearance.avatarShape} />
						<div class="reply-author-text" class:has-subtitle={hasSubtitle}>
							<RichText text={reply.user.name} className="reply-name" maxLines={1} />
							{#if hasSubtitle}
								<span class="reply-subtitle" title={subtitle}>{subtitle}</span>
							{/if}
						</div>
					</div>
				{/if}
				{#each contents as content}
					{#if !content.isEmpty}
						<div class:limited={hasTarget}><RichText text={content} /></div>
					{/if}
				{/each}
				{#if canRevealWarning}
					<button
						type="button"
						aria-expanded={warningRevealed}
						onclick={(event) => {
							event.stopPropagation();
							if (warningRevealed) revealedWarnings.delete(key);
							else revealedWarnings.set(key, readingContent);
						}}
					>
						{warningRevealed ? m.postShowLess() : m.postShowMore()}
					</button>
				{/if}
				{#if reply.createdAt.isKnown}
					<div class="reply-time" title={reply.createdAt.full}>
						{appearance.absoluteTimestamp ? reply.createdAt.absolute : reply.createdAt.relative}
					</div>
				{/if}
			</div>
			{#if thumbnail?.type === 'Image'}
				<img src={thumbnail.previewUrl} alt={thumbnail.description ?? ''} loading="lazy" />
			{/if}
		</div>
	{/each}

	{#if hasTarget || canExpandInline}
		<button
			type="button"
			aria-expanded={hasTarget ? undefined : isExpanded}
			onclick={(event) => {
				event.stopPropagation();
				if (deepLink.canPerformClickEvent(preview.target)) deepLink.performClickEvent(preview.target);
				else expanded = !expanded;
			}}
		>
			{#if isExpanded}
				{m.postShowLess()}
			{:else if actionCount != null}
				{m.replyPreviewViewAllCount({ count: new Intl.NumberFormat().format(actionCount) })}
			{:else if hasTarget}
				{m.replyPreviewViewAll()}
			{:else}
				{m.replyPreviewShowMore()}
			{/if}
		</button>
	{/if}
</div>

<style>
	.reply-preview {
		display: grid;
		gap: 0.375rem;
		min-width: 0;
		padding-block: 0.125rem;
		padding-inline-start: 0.75rem;
		color: var(--post-text-readable);
		font-size: 0.96rem;
		line-height: 1.5;
	}

	.reply-preview.has-replies {
		border-inline-start: 1px solid var(--color-base-300);
	}

	.reply-row {
		display: flex;
		align-items: flex-start;
		gap: 0.5rem;
	}

	.reply-row.clickable {
		cursor: pointer;
	}

	.reply-text {
		flex: 1;
		min-width: 0;
		overflow-wrap: anywhere;
	}

	.reply-author {
		display: flex;
		align-items: center;
		gap: 0.375rem;
		margin-block-end: 0.125rem;
		font-weight: 600;
	}

	.reply-author-text {
		display: flex;
		min-width: 0;
		flex: 1;
		align-items: baseline;
		gap: 0.25rem;
	}

	.reply-author-text.has-subtitle :global(.reply-name) {
		max-width: 60%;
		flex-shrink: 0;
	}

	.reply-subtitle {
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-weight: 400;
	}

	.reply-subtitle,
	.reply-time {
		color: var(--post-text-muted);
		font-size: 0.82rem;
	}

	.reply-time {
		margin-block-start: 0.125rem;
	}

	.limited {
		display: -webkit-box;
		-webkit-box-orient: vertical;
		-webkit-line-clamp: 3;
		line-clamp: 3;
		overflow: hidden;
	}

	img {
		width: 42px;
		height: 42px;
		object-fit: cover;
		border-radius: 6px;
	}

	button {
		justify-self: start;
		min-height: 2rem;
		color: var(--post-primary);
		font-size: 0.84rem;
		font-weight: 600;
		cursor: pointer;
	}

	.reply-preview > button {
		font-weight: 500;
	}

	button:hover {
		text-decoration: underline;
	}
</style>
