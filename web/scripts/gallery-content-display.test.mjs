import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import test from 'node:test';
import { compile } from 'svelte/compiler';
import {
	resolveGalleryPostText,
	resolveGalleryPostTexts,
	shouldShowGalleryContent,
} from '../src/lib/components/search/galleryContentUtils.ts';

function text(raw, isEmpty = raw.length === 0) {
	return { raw, isEmpty };
}

test('shouldShowGalleryContent resolves Auto, Show, and Hide against preferred flag', () => {
	assert.equal(shouldShowGalleryContent('Auto', false), false);
	assert.equal(shouldShowGalleryContent('Auto', true), true);
	assert.equal(shouldShowGalleryContent('Show', false), true);
	assert.equal(shouldShowGalleryContent('Show', true), true);
	assert.equal(shouldShowGalleryContent('Hide', true), false);
	assert.equal(shouldShowGalleryContent('Hide', false), false);
});

test('resolveGalleryPostText returns CW text when collapsed and respects translation state', () => {
	const cwOriginal = text('Content warning');
	const cwTranslated = text('内容警告');
	const bodyOriginal = text('Body text');
	const bodyTranslated = text('正文内容');

	const untranslated = {
		translationDisplayState: 'Hidden',
		contentWarning: { original: cwOriginal, translation: cwTranslated },
		content: { original: bodyOriginal, translation: bodyTranslated },
	};
	assert.equal(resolveGalleryPostText(untranslated, false), cwOriginal);

	const translated = {
		translationDisplayState: 'Translated',
		contentWarning: { original: cwOriginal, translation: cwTranslated },
		content: { original: bodyOriginal, translation: bodyTranslated },
	};
	assert.equal(resolveGalleryPostText(translated, false), cwTranslated);

	const translatedWithoutCwTranslation = {
		translationDisplayState: 'Translated',
		contentWarning: { original: cwOriginal, translation: null },
		content: { original: bodyOriginal, translation: bodyTranslated },
	};
	assert.equal(resolveGalleryPostText(translatedWithoutCwTranslation, false), cwOriginal);
});

test('resolveGalleryPostText returns body text when CW is expanded and body is non-empty', () => {
	const cwOriginal = text('Content warning');
	const bodyOriginal = text('Body text');
	const bodyTranslated = text('正文内容');

	const untranslated = {
		translationDisplayState: 'Hidden',
		contentWarning: { original: cwOriginal, translation: null },
		content: { original: bodyOriginal, translation: bodyTranslated },
	};
	assert.equal(resolveGalleryPostText(untranslated, true), bodyOriginal);

	const translated = {
		translationDisplayState: 'Translated',
		contentWarning: { original: cwOriginal, translation: null },
		content: { original: bodyOriginal, translation: bodyTranslated },
	};
	assert.equal(resolveGalleryPostText(translated, true), bodyTranslated);
});

test('resolveGalleryPostText falls back to CW text when CW is expanded and body is empty', () => {
	const cwOriginal = text('Pixiv illustration title');
	const cwTranslated = text('Pixiv 插画标题');
	const emptyBody = text('');

	const post = {
		translationDisplayState: 'Hidden',
		contentWarning: { original: cwOriginal, translation: cwTranslated },
		content: { original: emptyBody, translation: null },
	};
	assert.equal(resolveGalleryPostText(post, true), cwOriginal);

	const translatedPost = {
		translationDisplayState: 'Translated',
		contentWarning: { original: cwOriginal, translation: cwTranslated },
		content: { original: emptyBody, translation: null },
	};
	assert.equal(resolveGalleryPostText(translatedPost, true), cwTranslated);
});

test('resolveGalleryPostText returns body text when CW is absent or empty', () => {
	const bodyOriginal = text('Plain caption');
	const emptyCw = text('');

	assert.equal(
		resolveGalleryPostText(
			{
				translationDisplayState: 'Hidden',
				contentWarning: null,
				content: { original: bodyOriginal, translation: null },
			},
			false,
		),
		bodyOriginal,
	);
	assert.equal(
		resolveGalleryPostText(
			{
				translationDisplayState: 'Hidden',
				contentWarning: { original: emptyCw, translation: null },
				content: { original: bodyOriginal, translation: null },
			},
			false,
		),
		bodyOriginal,
	);
});

test('resolveGalleryPostTexts returns bilingual original and translation when showOriginalWithTranslation is enabled', () => {
	const original = text('Original caption');
	const translated = text('Translated caption');
	const cwOriginal = text('Original CW');
	const cwTranslated = text('Translated CW');
	const post = {
		translationDisplayState: 'Translated',
		contentWarning: { original: cwOriginal, translation: cwTranslated },
		content: { original, translation: translated },
	};

	assert.deepEqual(resolveGalleryPostTexts(post, false, true), [cwOriginal, cwTranslated]);
	assert.deepEqual(resolveGalleryPostTexts(post, true, true), [original, translated]);
	assert.deepEqual(resolveGalleryPostTexts(post, true, false), [translated]);
});

async function compileCss(relativePath) {
	const source = await fs.readFile(new URL(relativePath, import.meta.url), 'utf8');
	const { css, warnings } = compile(source, { filename: relativePath, generate: 'server' });
	assert.equal(warnings.length, 0, `Unexpected Svelte compiler warnings in ${relativePath}`);
	return css?.code ?? '';
}

test('SearchGalleryGrid typography matches Post body and -2 secondary author with inline avatar', async () => {
	const [postCss, headerCss, avatarCss, galleryCss] = await Promise.all([
		compileCss('../src/lib/components/UiTimeline/Post.svelte'),
		compileCss('../src/lib/components/UiTimeline/post/PostHeader.svelte'),
		compileCss('../src/lib/components/UiTimeline/post/PostAvatar.svelte'),
		compileCss('../src/lib/components/search/SearchGalleryGrid.svelte'),
	]);

	const postTextFont = postCss.match(/\.post-text[^{]*\{[^}]*font-size:\s*([^;]+);/)?.[1];
	const postTextLineHeight = postCss.match(/\.post-text[^{]*\{[^}]*line-height:\s*([^;]+);/)?.[1];
	const handleFont = headerCss.match(/\.handle[^{]*\{[^}]*font-size:\s*([^;]+);/)?.[1];
	const inlineAvatarSize = avatarCss.match(/\.avatar-quote[^{]*\.avatar-reply[^{]*\{[^}]*--avatar-size:\s*([^;]+);/)?.[1];

	assert.equal(postTextFont, '0.96rem');
	assert.equal(postTextLineHeight, '1.5');
	assert.equal(handleFont, '0.82rem');
	assert.equal(inlineAvatarSize, '1.25rem');

	assert.match(galleryCss, new RegExp(`\\.gallery-caption[^{]*\\{[^}]*font-size:\\s*${postTextFont};`));
	assert.match(galleryCss, new RegExp(`\\.gallery-caption[^{]*\\{[^}]*line-height:\\s*${postTextLineHeight};`));
	assert.match(galleryCss, new RegExp(`\\.gallery-text-fallback[^{]*\\{[^}]*font-size:\\s*${postTextFont};`));
	assert.match(galleryCss, new RegExp(`\\.gallery-text-fallback[^{]*\\{[^}]*line-height:\\s*${postTextLineHeight};`));
	assert.match(galleryCss, new RegExp(`\\.author-name[^{]*\\{[^}]*font-size:\\s*${handleFont};`));
	assert.match(galleryCss, /\.author-name[^{]*\{[^}]*font-weight:\s*400;/);
	assert.match(galleryCss, new RegExp(`\\.author-avatar[^{]*\\{[^}]*width:\\s*${inlineAvatarSize};`));
	assert.match(galleryCss, new RegExp(`\\.author-avatar[^{]*\\{[^}]*height:\\s*${inlineAvatarSize};`));
	assert.match(galleryCss, /\.gallery-caption-skeleton[^{]*\{[^}]*display:\s*grid;/);
	assert.match(galleryCss, /\.gallery-caption-skeleton-line[^{]*\{[^}]*height:\s*0\.85rem;/);
	assert.match(galleryCss, /\.author-avatar-skeleton-square[^{]*\{[^}]*border-radius:\s*0\.35rem;/);
});
