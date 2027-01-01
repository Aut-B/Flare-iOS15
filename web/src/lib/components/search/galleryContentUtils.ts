export type GalleryContentDisplayMode = 'Auto' | 'Show' | 'Hide';

export type GalleryRichText = {
	isEmpty: boolean;
};

export type GalleryTranslatableText<T extends GalleryRichText = GalleryRichText> = {
	original: T;
	translation?: T | null;
};

export type GalleryPostTextSource<T extends GalleryRichText = GalleryRichText> = {
	translationDisplayState: string;
	content: GalleryTranslatableText<T>;
	contentWarning?: GalleryTranslatableText<T> | null;
};

function visibleTranslatableTexts<T extends GalleryRichText>(
	text: GalleryTranslatableText<T>,
	isTranslated: boolean,
	showOriginalWithTranslation: boolean,
): T[] {
	if (isTranslated && text.translation) {
		return showOriginalWithTranslation
			? [text.original, text.translation]
			: [text.translation];
	}
	return [text.original];
}

export function shouldShowGalleryContent(
	display: GalleryContentDisplayMode,
	preferred: boolean,
): boolean {
	switch (display) {
		case 'Show':
			return true;
		case 'Hide':
			return false;
		case 'Auto':
			return preferred;
	}
}

export function resolveGalleryPostTexts<T extends GalleryRichText>(
	post: GalleryPostTextSource<T>,
	expandContentWarning: boolean,
	showOriginalWithTranslation = false,
): T[] {
	const isTranslated = post.translationDisplayState === 'Translated';
	const bodyTexts = visibleTranslatableTexts(
		post.content,
		isTranslated,
		showOriginalWithTranslation,
	).filter((item) => !item.isEmpty);
	const cwTexts = post.contentWarning
		? visibleTranslatableTexts(
				post.contentWarning,
				isTranslated,
				showOriginalWithTranslation,
			).filter((item) => !item.isEmpty)
		: [];
	if (cwTexts.length > 0 && (!expandContentWarning || bodyTexts.length === 0)) {
		return cwTexts;
	}
	return bodyTexts;
}

export function resolveGalleryPostText<T extends GalleryRichText>(
	post: GalleryPostTextSource<T>,
	expandContentWarning: boolean,
): T {
	const texts = resolveGalleryPostTexts(post, expandContentWarning, false);
	return texts[0] ?? post.content.original;
}
