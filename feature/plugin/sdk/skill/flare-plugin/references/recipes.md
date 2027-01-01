# Capability recipes

Use the [capability matrix](capabilities.md) for required operation sets and
[type declarations](../flare-plugin.d.ts) for full signatures. Every method also
receives `context`. Sections below describe the available services. Code fragments
use site-specific helpers such as `api`, `mapPost`, and `mapProfile`; implement
them from the website contract and [HTTP rules](runtime-http.md), then place
the service in the single `defineFlareSocialPlugin` registration. These are adaptation
recipes, not separate installable plugins.

## Timeline

`timeline.page(TimelinePageRequestV1)` returns `PageV1<TimelineItemV1>`. Declare a static
default timeline and explicit supported directions. Read `timelineId`,
`parameters`, and the nested `page`, route to the corresponding website endpoint,
and map its continuation to olderCursor/newerCursor. The
[template](../assets/github-template/plugin.js) implements refresh/older paging,
empty pages, credential reads, typed errors, and browser-link posts.

For multiple timelines, use stable IDs such as home/local/bookmarks and a bounded
switch over those IDs. Unknown IDs should produce Unsupported, not accidentally
load the default timeline. Dynamic IDs come from [tab catalog](#tab-catalog).
Test refresh, a second page, an empty continued page, and genuine exhaustion.
For automatic tab selection, platform names/icons and manual-add labels, follow
the [tab presentation rules](manifest.md#default-and-manually-added-tabs).

## Temporary timeline pages (API v2)

Use this for a comment's child replies or a forum floor's sublist. Declare
`apiVersion: 2`, the `flare.datasource.timeline-page/v1` capability with `load`,
and the supported paging directions. Negotiate it at login and register the
handler under `capabilities.timelinePage`:

```js
const timelinePageServiceFragment = {
  async load({ pageId, page }, context) {
    if (pageId !== "comment_replies") {
      throw flare.error({ code: "NotFound", message: { value: "Unknown replies page" } });
    }
    const remote = await loadWebsiteReplies({
      parentId: page.parameters.parentId,
      sort: page.parameters.sort,
      direction: page.direction,
      cursor: page.cursor,
      limit: page.limit,
    }, context);
    return {
      items: remote.items.map(item => ({ type: "post", post: mapComment(item, context) })),
      olderCursor: remote.nextCursor,
      endReached: remote.finished,
    };
  },
};
```

Implement `loadWebsiteReplies` and `mapComment` from verified website responses.
Give the entry post or quote a [timelinePage target](capabilities.md#api-v2-temporary-timeline-pages)
with the same pageId and its parent/sort parameters; read those only from
`page.parameters`. No home timeline or tabCatalog registration is needed.

Map actual parent/reply relationships and preserve opaque cursors, including a
cursor after an empty page. For native Reply, implement comment `post.detail`
and compose/v2 reference handling from stable comment keys; page parameters do
not become Compose context. Follow the page contract for stable targets in
detail/mutation results. The [offline showcase](../examples/timeline-showcase/README.md)
contains a complete registration, quote entry, nested pages and empty-page continuation.

## Search

The five core methods receive `SearchRequestV1 { query, page }`; API v2 adds `searchPage` and `suggest` with their own request shapes:

| Method | Return |
| --- | --- |
| posts | PageV1<TimelineItemV1> |
| profiles | PageV1<ProfileV1> |
| discoverPosts | PageV1<TimelineItemV1> |
| discoverProfiles | PageV1<ProfileV1> |
| discoverHashtags | PageV1<HashtagV1> |
| searchPage (API v2) | PageV1<TimelineItemV1 \| ProfileV1 \| HashtagV1> for `SearchPageRequestV1` |
| suggest (API v2) | SearchSuggestionsV1 (`{ users?, hashtags? }`) for `SearchSuggestRequestV1` |

Declare at least one of these operations in `flare.datasource.search/v1` and
register the matching methods under `capabilities.search`. For API v2 custom
search tabs and live suggestions, pair `searchPage` with `platform.searchTabs`
and follow the [search tabs and suggestions contract](capabilities.md#api-v2-search-tabs-and-suggestions). Login can negotiate
any supported nonempty subset. Omit the search capability from the login result
when that account supports none. An empty page is valid for an enabled operation
with no results.

The Host sends a search query to `posts` and `profiles` and an empty query to the
three Discover operations. Trending tags can appear independently. Selecting a
tag to search for posts requires `posts`. Profile results can appear independently
of `profile` lookup and open a native profile when lookup is available.

Use `["refresh"]` for a single page or `["refresh", "older"]` to allow more pages.
Encode queries as URL parameters and keep cursors specific to the query and
operation. Test non-ASCII queries and empty results.

## Profile

| Method | Input | Return |
| --- | --- | --- |
| byId | key + optional entityToken | ProfileV1 |
| byHandle | handle, host | ProfileV1 |
| timeline | profile key, optional tabId, parameters, page | PageV1<TimelineItemV1> |
| following / followers | key, optional entityToken, page | PageV1<ProfileV1> |

byId/byHandle are required together; the other operations are optional. Preserve
the website's canonical identity while translating handles to IDs. byHandle's
host is lookup data, not permission to request an arbitrary origin. A profile
tab requires both a manifest profileTabs entry and the timeline operation;
`display: "Grid"` changes presentation, not the return type, and `selfOnly: true`
restricts the tab to the signed-in account's own profile. Map media-only
tabs through parameters as Pixelfed does. For signed-in profile editing on API v2,
pair `profile/v1` with [account profile editing](capabilities.md#api-v2-account-profile-editing). Test equivalent handles, a missing
profile, and stable keys between login and lookup.

## Post and semantic actions

| Method | Input | Return |
| --- | --- | --- |
| detail | EntityRequestV1 | TimelinePostV1 (`{ post, presentation? }`) |
| context | EntityPageRequestV1 | PageV1<TimelineItemV1> |
| contextTabs (API v2) | EntityRequestV1 | PostContextTabsV2 |
| contextPage (API v2) | PostContextPageRequestV2 | PageV1<TimelineItemV1> |
| delete | EntityRequestV1 | deleted or noChange |
| mutate | MutationRequestV1 | updatedPost, deleted, invalidate, or noChange |

Only detail is required in API v1. In API v2, a plugin that provides `manga`, `gallery`,
or `article` without native post detail may declare `post` with `mutate` alone so
authenticated accounts can toggle `Bookmark` or `Favourite` while comment rows stay non-clickable.
Map context into the site's meaningful thread order.
Attach supported semantic actions to returned posts:

```js
const actions = [{
  action: remote.favourited ? "Unfavourite" : "Favourite",
  active: remote.favourited,
  enabled: true,
  count: remote.favourites_count,
  actionToken: remote.action_token,
}];
```

`mutate` receives `{ key, action, actionToken?, parameters }`. Map the semantic
action to a verified endpoint, including the inverse action; do not send the
enum name as a URL without a documented mapping. It is distinct from `delete`.

```js
const postServiceFragment = {
  async mutate(request, context) {
    const updated = await mutateWebsitePost(request, context);
    return { type: "updatedPost", post: mapPost(updated, context) };
  },
};
```

Return updatedPost when the server supplies authoritative new state. Return
`{ type: "invalidate", keys: [request.key] }` when affected content must be
reloaded; `deleted` only after deletion, and `noChange` for a successful outcome
that supplies no replacement state. A remote failure should throw, enabling the
Host's failure behavior. Do not return updatedProfile from post.mutate. Updated
post keys must match the requested entity; invalidation keys must be unique.
Test action/inverse, disabled active state, failure, and views of the same entity.

See [timeline interactions](wire-data.md#timeline-items-and-interactions) for Vote,
React/Unreact and user-card actions, including their result contracts.

### Post detail tabs

In API v2, declare and negotiate `contextTabs` and `contextPage` alongside
`detail`. Return the requested post from `detail` and put its ancestors in
`presentation.inlineParents`. `contextTabs({ key }, context)` returns an ordered
list of tabs for that post. Return `{ tabs: [] }` to show its post and ancestors alone.

```json
{
  "tabs": [
    {
      "id": "replies",
      "title": { "key": "post.replies", "fallback": "Replies" },
      "filter": {
        "options": [
          { "id": "top", "title": { "value": "Top" } },
          { "id": "recent", "title": { "value": "Recent" } }
        ],
        "defaultOptionId": "top"
      }
    },
    { "id": "related", "title": { "value": "Related" } }
  ],
  "replyTabId": "replies"
}
```

Return up to 16 tabs. IDs use `[A-Za-z][A-Za-z0-9_.-]{0,127}` and stay stable
across requests and locales. Tab IDs must be unique. A tab may include one
single-select filter with 1–32 uniquely identified options and a matching default.
Use `WireTextV1` for tab and option titles, with catalog keys and fallbacks
for translated labels.

`contextPage({ key, tabId, filterId, page }, context)` returns that selection's
`PageV1<TimelineItemV1>`. The host omits `filterId` for an unfiltered tab. Return
the tab's rows and keep the current post and its ancestors in `detail`. Scope
each cursor to the post key, tab ID and filter selection.

When legacy `context` is unavailable, sharing uses the tab named by
`replyTabId` and that tab's default filter. Omit `replyTabId` if none of the
tabs supplies replies for sharing.

## Relation

Declare state and mutate, plus static `relationActions`, for example:

```json
{
  "operations": { "state": {}, "mutate": {} },
  "relationActions": ["follow", "block", "mute"]
}
```

`state(EntityRequestV1)` returns RelationV1; profile relation controls call
`mutate(MutationRequestV1)` and accept updatedRelation or noChange. Timeline user
buttons also accept updatedProfile/deleted; see [user actions](wire-data.md#timeline-items-and-interactions). Supported action pairs are Follow/Unfollow,
Block/Unblock, Mute/Unmute. Return the **complete authoritative relation** after
a mutation, including any server-side side effects (blocking may also unfollow)
and replacement actionTokens. Missing relation booleans default false, so a
partial updatedRelation can clear real state.

```js
const result = {
  type: "updatedRelation",
  relation: {
    profileKey: request.key,
    following: server.following,
    followedBy: server.followed_by,
    blocking: server.blocking,
    muting: server.muting,
    actionTokens: server.next_action_tokens,
  },
};
```

Validate/map `server.next_action_tokens` to known semantic action names. Test all
declared action pairs and account isolation; do not maintain durable relation
state in plugin globals.

## Compose

Declare `flare.datasource.compose/v2` with publish and conservative composeDefaults,
including a required supportedTypes set. `compose.publish` receives
`ComposeRequestV2`: text, visibility, languages, assets, sensitive, optional
spoilerText/reference/poll, and returns `{ post: PostV1 }`.

For friends-only or self-only publishing, negotiate `flare.datasource.compose/v3`
and implement `composeV3.publish`. It receives the same fields with the expanded
visibility values. Apply the selected visibility on the website and report
the resulting private post with `extendedVisibility`. See [compose defaults](manifest.md#compose-defaults).

- No reference means a new post.
- `{ type: "reply", key: { id, host } }` means reply to that exact target.
- `{ type: "quote", key: { id, host } }` means quote that exact target.

There is no legacy replyTo/quoteTo alias. Preserve opaque IDs and target hosts;
do not infer a mode from text, replace a target with its quoted original, or
convert an empty quote to an ordinary repost. Repost remains a post mutation.
The editor and publish adapter reject unsupported modes before upload/invocation.
Quotes retain the existing requirement for text or media and the ordinary minimum
attachment count; only replies waive that minimum.

Expose post `Reply` / `Quote` action descriptors for the applicable targets.
Both open the composer, gated by supportedTypes; Quote does not require repost
mutation support. A website that cannot quote should omit quote from supportedTypes
and reject it in its handler as well. The Pixelfed sample declares new/reply only.

1. Translate supported fields to the website's payload. Reference targets are keys;
   do not confuse them with URLs. Poll duration is seconds, not milliseconds.
2. Upload assets using the Host multipart handle API. Check each result and use
   the returned remote media IDs. Honor alt text, MIME, size, and count constraints.
3. Publish and map the authoritative returned post. Handle partial upload failure
   without reporting that the post was published. Use the website's idempotency
   facility when available; do not blindly retry an ambiguous write.

See [multipart](runtime-http.md#body-recipes) and Pixelfed's complete publish
implementation. Only enable controls the adapter handles. Login/manifest config
merging is described in [compose defaults](manifest.md#compose-defaults).
Test text-only where allowed, required-media constraints, an upload failure,
alt text, reply/quote distinctions, unsupported-mode rejection, visibility, and
resulting post navigation. Old v1 packages continue to work unchanged for new posts and replies. When
adopting v2, update the manifest and handler together; existing accounts retain
negotiated publish access and restrictions without a new login.

## Notification

`notification.page({ filterId?, page })` returns `PageV1<TimelineItemV1>`;
`badge({})` returns `{ value: nonnegativeCount }`. Each may be declared separately,
but page requires a nonempty static notificationFilters list.

Filter IDs are `all`, `mention`, `comment`, `like`. Map them to the site's API.
Return post items with presentation.message and a stable presentation.notificationKey,
or standalone message/user/userList items. Message kinds are listed in MessageKindV1.
Preserve the event actor and timestamp; two events referencing one post need
distinct notification keys. Test those events together and filters with empty pages.

## List

The Host requires all list operations:

| Method | Input | Return |
| --- | --- | --- |
| page | PageRequestV1 directly | PageV1<SocialListV1> |
| detail | EntityRequestV1 | SocialListV1 |
| create / update | `{ id?, title?, entityToken? }` | SocialListV1 |
| delete | Same mutation request | deleted or noChange |
| timeline | EntityPageRequestV1 | PageV1<TimelineItemV1> |
| members / memberships | EntityPageRequestV1 | PageV1<ProfileV1> / PageV1<SocialListV1> |
| addMember | `{ listId, profileKey, entityToken? }` | ProfileV1 |
| removeMember | Same member request | deleted or noChange |

For memberships, the entity is the profile whose memberships are requested;
for list detail/timeline/members it identifies the list. Keep list IDs stable
across creation, editing, and paging. Preserve entityToken where the website
needs revision data. Validate title and operation-specific optional fields;
an optional TypeScript property does not mean every operation can omit it.
Test create → add member → members/memberships → remove member → delete.

## Direct message

All methods are required:

| Method | Input | Return |
| --- | --- | --- |
| rooms | PageRequestV1 directly | PageV1<DirectMessageRoomV1> |
| room | EntityRequestV1 | DirectMessageRoomV1 |
| messages | roomKey, page, optional roomEntityToken | PageV1<DirectMessageV1> |
| send | roomKey, text, optional roomEntityToken | DirectMessageV1 |
| delete | roomKey, messageKey, optional roomEntityToken/messageEntityToken | deleted or noChange |
| leave | EntityRequestV1 | deleted or noChange |
| create | EntityRequestV1 identifying the other profile | DirectMessageRoomV1 |
| badge | Empty object | `{ value: count }` |
| canSend | EntityRequestV1 identifying the other profile | `{ value: boolean }` |

Populate participants, sender, roomKey, and fromCurrentAccount accurately.
Messages and a room's lastMessage must belong to that room. `send` in v1 takes
text, not an invented media-attachment array.

For `messages`, support newer polling only when implemented. Return newerCursor
even for empty successful polls if the server advances it. Keep this separate
from roomEntityToken and history olderCursor. Sending a message is not a new
polling cursor. Test two rooms with different cursors, empty newer pages, failed
polls, history loading, send/delete, and a denied canSend result.

## Article

Declare detail and comments. Return a timeline PostV1 with
`detailType: "article"` and a key that article.detail understands.
`article.detail(EntityRequestV1)` returns ArticleV1 with key/title/content;
`comments(EntityPageRequestV1)` returns PageV1<TimelineItemV1>.

Map full text to sanitized HTML/plain rich text, keep images in meaningful
content order, and request mediaNetwork for remote covers/HTML images. A site
with no comments can return `{ items: [], endReached: true }` when that genuinely
represents its content. Test the preview click, long content, relative HTML
URLs, comments, and an unavailable article. A browser-only link feed can instead
use detailType link without declaring article capability.

## Gallery

Declare detail, comments, and recommendations; preview posts use
`detailType: "gallery"`.

| Method | Input | Return |
| --- | --- | --- |
| detail | EntityRequestV1 | GalleryV1 |
| comments / recommendations | EntityPageRequestV1 | PageV1<TimelineItemV1> |
| ugoiraMetadata (optional) | EntityRequestV1 | UgoiraMetadataV1 |

Gallery detail needs key/title/createdAt/url and 1..100 MediaV1 entries (including
Ugoira when its metadata operation is available).
Orientation is horizontal or vertical (default vertical). Preserve image order,
dimensions, descriptions, and the gallery's action state. Bookmark behavior
additionally requires post mutation capability, a matching semantic descriptor,
and an account; gallery capability alone does not implement mutations. Preserve
the same entity key across preview, gallery, and mutation responses. Test grid
navigation, empty/no-comment results, image permissions, and bookmark refresh.

## Manga

Declare `apiVersion: 2` and `flare.datasource.manga/v1` with required `detail` and
`pages` (plus `permissions.mediaNetwork: true`). Preview posts use `detailType: "manga"`,
or `{ type: "mangaChapter", key, chapterId }` on `PostV1.target` to jump straight into a chapter.

| Method | Input | Return |
| --- | --- | --- |
| detail | EntityRequestV1 | MangaV1 |
| pages | MangaPagesRequestV1 (`{ key, chapterId, entityToken?, chapterToken?, offset?, limit?, cursor? }`) | MangaPagesV1 (`{ pages, offset?, totalCount?, nextCursor?, endReached? }`) |
| pageImage (optional) | MangaPageImageRequestV1 (`{ key, chapterId, pageId, pageToken, entityToken?, chapterToken?, attempt?, reason?, failedUrl? }`) | MangaPageMediaV1 (`image` or `gif` only) |
| comments / recommendations (optional) | EntityPageRequestV1 | PageV1<TimelineItemV1> |

Return `chapters` (or up to 32 `chapterGroups`, up to 5,000 chapters total) in
**ascending reading order** (`index 0` is chapter 1, `index i + 1` is the next chapter);
Flare defaults to descending display with a sort toggle. Every `chapter.id` must be
unique across the entire `MangaV1`. `tags` and `tagGroups` (up to 64 groups, 200 tags
per group) are mutually exclusive, as are `chapters` and `chapterGroups`. To open a
gallery-style tag listing natively inside Flare, give each `MangaTagV1` a
`timelinePage` target with `display: "Grid"` (and declare `flare.datasource.timeline-page/v1`):

```js
tags: [{
  name: "Sci-Fi",
  target: {
    type: "timelinePage",
    pageId: "tag",
    title: { value: "Sci-Fi" },
    parameters: { tag: "sci-fi" },
    display: "Grid",
  },
}]
```

Locked chapters
(`locked: true`) require either `chapter.url` or `MangaV1.url` so the reader can link to
the origin site.

Each `manga.pages` chunk returns 1..2,000 `MangaPageV1` entries (with `totalCount`
1..50,000 in range mode, or `nextCursor` + `endReached: false` in cursor mode;
`endReached` defaults to `true`). Every page must provide strictly one
of `media` (`type: "image" | "gif"` — video, audio, and ugoira are rejected) or `pageToken`
(only when `manga.pageImage` is declared and negotiated, for sites that resolve temporary
per-page image URLs on demand). Up to 3 `manga.pageImage` calls run concurrently across
isolated worker VMs (`workerLane`), so store cross-page or cross-chunk state (such as
`ptoken` tables) in `flare.storage`, never in module globals. Only `comments` and `recommendations` may declare paging
`directions`. Pair with API v2 `post.mutate` (without `post.detail`) when authenticated
accounts support bookmarking manga without post detail pages.

## Tab catalog

`tabCatalog.page(PageRequestV1)` returns `PageV1<TimelineSectionV1>`. Each section
contains `id`, WireText `title`, and a nested PageV1 of TimelineDescriptorV1.
Each descriptor has id/title/icon and optional display/parameters/iconUrl (HTTPS
image loaded through the account's media proxy when `permissions.mediaNetwork` is
granted, falling back to `icon`):

```js
const catalog = {
  items: [{
    id: "topics", title: { value: "Topics" },
    timelines: {
      items: [{ id: "photography", title: { value: "Photography" }, icon: "Featured", parameters: { topic: "photo" } }],
      endReached: true,
    },
  }],
  endReached: true,
};
```

The descriptor's ID/parameters reach timeline.page when selected; implement that
routing. A catalog still requires timeline.page and at least one static default
timeline. Do not promise an independent nested-catalog paging callback: v1
exposes only tabCatalog.page. Test selecting a descriptor and its resulting page.

## Guest access

Declare `platform.guest: { "enabled": true }` only if the declared read paths
work without credentials. In API v2, setting `platform.guest: { "enabled": true, "origin": "https://api.example.org" }`
enables standalone no-login plugin usage (`loginMethods: []` is allowed): Flare can offer
default guest Home tabs during initial installation and expose guest timelines, search,
discover, and detail routes without adding an account. Branch on context.scope/credentialAvailable when an
operation supports both account and guest calls. Guest requests stay at the
selected origin and have no account credential API. Test supported guest navigation in Flare,
including capability requirements for internal article/gallery/manga/post details.

## Localization

Manifest text accepts a string or `{ "key": "timeline.home", "fallback": "Home" }`.
Runtime WireText instead accepts `{ "value": "Home" }` or a localized object
with key/fallback and optional `args`. Exactly one of value/key is required;
localized WireText requires a fallback. Arguments use finite numbers, booleans,
or strings with valid names; omit null arguments.

`locales/en.json` contains a flat key-to-string map:

```json
{ "timeline.home": "Home", "error.limited": "Try again in {seconds} seconds" }
```

Ensure manifest keys exist in the default catalog, and include runtime keys as
well for translated errors/titles. Resolution tries exact BCP-47 tag,
language-script, language, default locale, then fallback. Only named `{argument}`
substitution is supported; there is no plural/select message syntax. Test an
unavailable locale and a missing translation falling back to the default.

## Deep Links

Deep Links are manifest-only structured rules, not a JavaScript resolver:

```json
{
  "origin": "$accountOrigin",
  "path": [{ "type": "literal", "value": "posts" }, { "type": "capture", "name": "id" }],
  "target": { "type": "Post", "value": "{id}" }
}
```

Place the rule in `platform.deepLinks`. Origin must be `$accountOrigin` or a
declared auth origin. Paths contain 1..32 literal/capture segments with unique
capture names. Targets are `Profile`, `Post`, `Timeline`, `Browser`. Entity target
values reference captured values; the current validator allows only capture
substitutions, not arbitrary literal prefixes. Timeline target value is a
declared static timeline ID; Browser takes no value. No wildcard/regex/callback
field is available. Target capability and account/guest availability still
matter. Test matching/nonmatching paths and URI encoding with the actual Host;
detailType link explicitly bypasses this internal matching path.

## API v2 HTTP session state

Declare `apiVersion: 2` to inspect application headers and handle each redirect.
Inside an account method, a single-hop sketch is:

```js
const { value: state, revision } = await flare.credential.read({ withRevision: true });
const response = await flare.http.request({
  url: context.origin + "/session",
  redirect: "manual",
  cookies: state.cookies,
  headers: { Referer: context.origin + "/", "X-Csrf-Token": state.csrf },
});
const cookieUpdates = response.headers["set-cookie"] || [];
const nextUrl = response.redirectUrl;
// Interpret cookieUpdates against response.url using the platform's Cookie rules.
// Extract body tokens with JSON.parse(response.body), then construct the next
// request's explicit headers/form. Do not replay all response headers.
// After verification, replace the complete JSON using expectedRevision.
```

This sketch omits the platform-specific Cookie parser, expiry/deletion rules,
refresh coordination, and next-hop loop. The Host supplies no Cookie jar and no
timer/sleep API. Bound every chain by the invocation deadline. CAS failure means
reread local state; it does not justify repeating an already consumed remote
exchange or write. See [HTTP limits](runtime-http.md#http-request-and-response).
