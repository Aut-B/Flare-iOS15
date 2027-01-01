export type HashtagDescriptionTarget = {
	hashtag: string;
	description?: string | null;
	searchContent?: string | null;
};

export function distinctHashtagDescription(hashtag: HashtagDescriptionTarget): string | null {
	const desc = hashtag.description?.trim() ?? '';
	if (!desc) return null;
	const descLower = desc.toLowerCase();
	const title = hashtag.hashtag.trim();
	if (descLower === title.toLowerCase()) return null;
	const bareTitle = title.replace(/^#+/, '').trim();
	if (bareTitle && descLower === bareTitle.toLowerCase()) return null;
	const searchText = hashtag.searchContent?.trim() ?? '';
	if (searchText && descLower === searchText.toLowerCase()) return null;
	return desc;
}
