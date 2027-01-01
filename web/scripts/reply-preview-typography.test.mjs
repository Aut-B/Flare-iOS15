import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import { test } from 'node:test';
import { compile } from 'svelte/compiler';

async function compileCss(relativePath) {
	const source = await fs.readFile(new URL(relativePath, import.meta.url), 'utf8');
	const { css, warnings } = compile(source, { filename: relativePath, generate: 'server' });
	assert.equal(warnings.length, 0, `Unexpected Svelte compiler warnings in ${relativePath}`);
	return css?.code ?? '';
}

test('ReplyPreview typography matches Post body, handle/time, and button sizing', async () => {
	const [postCss, headerCss, replyPreviewCss] = await Promise.all([
		compileCss('../src/lib/components/UiTimeline/Post.svelte'),
		compileCss('../src/lib/components/UiTimeline/post/PostHeader.svelte'),
		compileCss('../src/lib/components/UiTimeline/post/ReplyPreview.svelte'),
	]);

	const postTextFont = postCss.match(/\.post-text[^{]*\{[^}]*font-size:\s*([^;]+);/)?.[1];
	const postTextLineHeight = postCss.match(/\.post-text[^{]*\{[^}]*line-height:\s*([^;]+);/)?.[1];
	const postButtonFont = postCss.match(/\.text-button[^{]*\{[^}]*font-size:\s*([^;]+);/)?.[1];
	const handleFont = headerCss.match(/\.handle[^{]*\{[^}]*font-size:\s*([^;]+);/)?.[1];

	assert.equal(postTextFont, '0.96rem');
	assert.equal(postTextLineHeight, '1.5');
	assert.equal(handleFont, '0.82rem');
	assert.equal(postButtonFont, '0.84rem');

	assert.match(replyPreviewCss, new RegExp(`\\.reply-preview[^{]*\\{[^}]*font-size:\\s*${postTextFont};`));
	assert.match(replyPreviewCss, new RegExp(`\\.reply-preview[^{]*\\{[^}]*line-height:\\s*${postTextLineHeight};`));
	assert.match(replyPreviewCss, new RegExp(`\\.reply-subtitle[^{]*\\.reply-time[^{]*\\{[^}]*font-size:\\s*${handleFont};`));
	assert.match(replyPreviewCss, new RegExp(`button[^{]*\\{[^}]*font-size:\\s*${postButtonFont};`));
});
