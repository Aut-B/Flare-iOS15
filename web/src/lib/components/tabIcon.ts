import type { IconType } from '@flare/web-presenters/homeTimelineWithTabs.svelte';

export function tabImageSource(icon: IconType): string | null {
	switch (icon.type) {
		case 'Url':
			// Imported plugin tabs have no running plugin to authorize their image on the web.
			return icon.pluginId == null ? icon.url : null;
		case 'FavIcon':
			return `https://icons.duckduckgo.com/ip3/${icon.host}.ico`;
		default:
			return null;
	}
}

export function tabIconName(icon: IconType): string {
	if (icon.type === 'Material' || icon.type === 'Mixed') return icon.icon;
	if (icon.type === 'Url' && icon.fallback) return icon.fallback;
	return 'List';
}
