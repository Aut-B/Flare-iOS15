# Manifest reference

`manifest.json` is UTF-8 JSON. Hosts with additive compatibility ignore unknown
fields; comments and trailing commas remain invalid. Known fields and enum
spellings are case-sensitive and retain their validation.
Defaults below apply when a field is omitted; use omission for optional fields
rather than sending null for non-nullable values. Start from the complete
[social template manifest](../assets/github-template/manifest.json), or the
[translation/settings example](../examples/translation-settings/manifest.json).

## JSON Schema and editor support

The self-contained [manifest.schema.json](../manifest.schema.json) uses JSON Schema
draft-07. Editors such as VS Code use it for field completion, descriptions, enum
choices, required properties, ranges and static login/capability combinations.
The editor schema deliberately describes this SDK's exact authoring contract,
so it can flag unknown properties and operations as possible typos even when a
compatible Host would ignore them.
The initializer adds a `$schema` URL pinned to its SDK version. For a published
SDK, use the URL for your installed version. For a source SDK, point to the local
schema to match the installed types and settings resources.

Set the `$schema` field at the manifest root to use the local SDK.

```json
{
  "$schema": "./node_modules/flare-plugin-sdk/skill/flare-plugin/manifest.schema.json"
}
```

Install the SDK as a development dependency. All schema references are local to
that file, so editor validation can run offline.

Flare accepts `$schema` as optional editor metadata and never fetches or executes
it. Older Flare builds that reject it can still use editor assistance: remove
`$schema` from the manifest and associate the schema in VS Code workspace settings
(`.vscode/settings.json`):

```json
{
  "json.schemas": [{
    "fileMatch": ["/manifest.json"],
    "url": "./node_modules/flare-plugin-sdk/skill/flare-plugin/manifest.schema.json"
  }]
}
```

Schema validation does not fill defaults or replace Host validation. Flare also
checks unique IDs/interactions, canonical/approved origins, captured Deep Link
values, referenced timelines, localized catalog keys, relational compose limits,
actual JavaScript registration and runtime behavior. Some text limits use UTF-16
length in the Host rather than JSON Schema's Unicode code point count.

## Host API versions

Choose the target Flare build and use its supported capabilities. Both APIs use
`schemaVersion: 1`. Capability ID suffixes and the plugin's SemVer `version`
have their own versioning. For example, `compose/v3` can run under either Host
API on a build that implements the capability.

| Plugin feature | Host `apiVersion` |
| --- | --- |
| Social adapter using API v1 features | `1` |
| Application response headers, manual redirects, credential revisions or V2 WebCookie state, `userAgent` and metadata | `2` |
| Native HTML extraction and entity decoding (`flare.html.{extract,query,decodeEntities}`) | `2` |
| Static recommended origins and single-site origin restriction (`platform.recommendedOrigins`, `allowCustomOrigin: false`) | `2` |
| Platform default post media layout (`platform.mediaLayout`) | `2` |
| Platform default gallery content visibility (`platform.showGalleryContent`) | `2` |
| Interactive WebView session challenge recovery (`flare.datasource.session-challenge/v1`) | `2` |
| QR login (`QrCode`) | `2` |
| Configurable post detail tabs (`contextTabs` and `contextPage`) | `2` |
| Custom search tabs, `searchPage`, and search suggestions (`platform.searchTabs`, `searchPage`, `suggest`) | `2` |
| Account profile editing (`flare.datasource.account-edit/v1`) | `2` |
| Plugin storage, text translation or offline settings | `2` |
| Existing-account actions or `flare.datasource.account-http/v1` | `2` |
| Temporary timelines using `flare.datasource.timeline-page/v1` | `2` |
| Timeline post processing (`timelineProcessor`) | `2` |
| Manga detail and reader using `flare.datasource.manga/v1` | `2` |
| Standalone guest plugin origin (`platform.guest.origin`) | `2` |
| `post.mutate` without `post.detail` | `2` |

Within Host API v2, `translation.apiVersion`, `platformExtension.apiVersion`,
`timelineProcessor.apiVersion` and `settings.bridgeVersion` are each `1`. See [V1 migration](../ABI.md#migrate-an-api-v1-plugin)
for existing accounts and upgrade validation.

## Root object

| Field | Required / default | Contract |
| --- | --- | --- |
| `$schema` | Omitted | Editor schema URL/path only; never loaded by Flare |
| `schemaVersion` | `1` | Manifest schema, currently exactly 1 |
| `apiVersion` | Required | `1` or `2` according to the [Host API requirements](#host-api-versions) |
| `id` | Required | Stable reverse-domain plugin ID; `[a-z][a-z0-9]*(?:\.[a-z][a-z0-9-]*)+` |
| `version` | Required | Plugin SemVer, independent of the repository snapshot tag and npm SDK version |
| `defaultLocale` | `"en"` | BCP-47 locale tag |
| `name` | Required | Manifest text |
| `description` | Omitted | Manifest text |
| `permissions` | `{}` | Permission object below |
| `platform` | Omitted or `null` | One social platform object, when providing social capabilities |
| `translation` | Omitted or `null` | [Text translation provider](storage-and-settings.md#text-translation) on Host API v2 |
| `platformExtension` | Omitted or `null` | [Authorized account actions](platform-extensions.md) on Host API v2 |
| `timelineProcessor` | Omitted or `null` | [Timeline post processor](#timeline-processor) on Host API v2 |
| `settings` | Omitted or `null` | [Packaged settings page](storage-and-settings.md#offline-settings-page) on Host API v2 |

Provide at least one of `platform`, `translation`, `platformExtension`, `timelineProcessor` or `settings`; any combination
is allowed. `platform`, `translation`, `platformExtension` and `timelineProcessor` require a background `plugin.js`.
A settings-only package needs no platform, login methods or background registration.
See the [storage, translation and settings contract](storage-and-settings.md) for
cache dependencies, page resources and a minimal settings-only manifest.

Manifest text is either a nonblank string or `{ "key": "plugin.name", "fallback":
"Example" }`. Every localized key used by the manifest must exist in the default
locale catalog. Plain strings need no locale file. This encoding differs from
runtime `WireTextV1`; see [localization](recipes.md#localization).

## Permissions

| Field | Default | Meaning |
| --- | --- | --- |
| `authOrigins` | `[]` | Up to 16 additional exact HTTPS origins for login, e.g. `https://login.example.org` |
| `httpOrigins` | `[]` | Up to 16 exact HTTPS origins for translation, timelineProcessor, settings and ordinary extension HTTP, or additional origins for login/account/guest HTTP |
| `mediaNetwork` | `false` | Allows automatic remote media loading, including avatars, HTML images, audio/video, and covers |

Auth and HTTP origins have no paths, trailing slash, query, fragment, wildcard, or URL
credentials. Use normalized host casing and omit the default `:443` port.
`authOrigins` does not grant account/guest HTTP access. `httpOrigins` does not
grant authorization-page, Cookie-probe, or Deep Link access. An origin may appear
in both lists when both uses are needed; expanding a login-only grant to HTTP
access is recorded as a new permission during installation review. Media permission
allows destinations across websites, including CDNs/federated servers; it does
not expand the HTTP API. See [origin rules](runtime-http.md#origins-and-permissions).

## Platform object

This object and the social declarations below apply only when `platform` is
provided. A plugin that has owned a platform ID retains that identity if a later
version omits the platform; see [update compatibility](publishing.md#updates-and-compatibility).

| Field | Required / default | Contract |
| --- | --- | --- |
| `id` | Required | Stable platform ID, `[A-Za-z][A-Za-z0-9_.-]{0,63}`; avoid built-in and other plugin platform IDs |
| `name`, `description` | Name required | Manifest text |
| `detector` | Omitted | `{ "priority": 0 }`; priority -10000..10000, requires `detector.detect` |
| `loginMethods` | `[]` | Login declarations below; method IDs unique and at most one method per interaction kind |
| `capabilities` | `{}` | Capability ID → declaration; up to 32 entries |
| `timelines` | `[]` | Static timeline declarations; timeline capability requires at least one |
| `profileTabs` | `[]` | Profile tab declarations; requires `profile.timeline` |
| `searchTabs` | `[]` | API v2: up to 16 static search tabs (`{ "id", "title", "kind", "filter"?, "parameters"? }`); must be paired with `flare.datasource.search/v1` `searchPage` |
| `deepLinks` | `[]` | Up to 64 structured rules; see [Deep Links](recipes.md#deep-links) |
| `composeDefaults` | Omitted | Required conservative defaults when declaring `compose.publish` |
| `composeDefaultsV3` | Omitted | Required defaults with visibility when declaring `composeV3.publish` |
| `guest` | Omitted | `{ "enabled": true, "origin": "https://api.example.org" }`; `enabled` defaults true; optional exact HTTPS `origin` (API v2) enables standalone no-login guest tabs, search, and detail routing (must be in `recommendedOrigins` when `allowCustomOrigin: false`) |
| `recommendedOrigins` | `[]` | API v2: up to 8 unique exact HTTPS origins (`{ "origin", "name"?, "description"? }`), shown in the service selector and matched statically at priority `0` without launching JS |
| `allowCustomOrigin` | `true` | API v2 when `false`: whether users may enter custom origins beyond `recommendedOrigins`; `false` requires nonempty `recommendedOrigins` and disables custom detector/login origins |
| `mediaLayout` | Omitted or `null` | API v2: `"grid"` or `"carousel"`; default post media layout for this platform when a post omits `preferredMediaLayout` (defaults to `"grid"`) |
| `showGalleryContent` | Omitted or `null` | API v2: boolean; default gallery content visibility for this platform when a post or feed omits `showGalleryContent` (defaults to `false`) |
| `credentialSchemaVersion` | `1` | Integer 1..1000000; changing it requires existing accounts to log in again |
| `timelineSchemaVersion` | `1` | Integer 1..1000000; changes timeline identity; see [upgrades](publishing.md#updates-and-compatibility) |

Other identifiers (method, field, timeline, tab, parameter, capture) generally use
`[A-Za-z][A-Za-z0-9_.-]{0,127}`. Parameter objects have at most 32 string values,
each at most 4096 characters. Plugin/platform IDs have their separate rules above.

### Capabilities

```json
{
  "flare.datasource.timeline/v1": {
    "operations": { "page": { "directions": ["refresh", "older"] } }
  }
}
```

An operation configuration is an object, not a function name or boolean.
`directions` defaults to `[]`, which the current loader treats as unrestricted;
declare the actually supported directions explicitly. Non-paging operations use
`{}` (on `flare.datasource.manga/v1`, only `comments` and `recommendations` may
declare `directions`; `detail`, `pages`, and `pageImage` must leave `directions` empty).
The [capability matrix](capabilities.md) defines exact names and required
sets. Known capability declarations with missing methods/operations fail
installation. Unknown capability IDs and operations are silently ignored before
their payloads are decoded, including during login and account restoration.
They never satisfy a known capability's required operation set. API/schema
versions and resource limits remain enforced.
Declarations containing only unsupported operations are omitted entirely.
An explicitly empty known declaration or an incomplete supported operation set
still fails validation.

`notificationFilters` belongs on the notification capability declaration and
must be nonempty when `page` is declared. Values: `all`, `mention`, `comment`,
`like`. `relationActions` belongs on the relation declaration and must be
nonempty. Values: `follow`, `block`, `mute`. Both default to empty and are static
arrays; placing them on another capability is invalid.

Host API v2 `flare.datasource.account-http/v1` requires `authenticate` and
`authOrigins`: 1–16 unique exact HTTPS origins or `$accountOrigin`. Other known
capabilities cannot declare authentication origins. It is account-only and must
be negotiated at login; it is not a displayable entry. See
[account HTTP providers](platform-extensions.md#supplying-authentication-from-a-social-plugin).

Host API v2 `flare.datasource.session-challenge/v1` requires `complete` and
`challengeProbes`: `1..16` Cookie probes on `$accountOrigin` or
`permissions.authOrigins` (`1..32` unique Cookie names per probe). Placing
`challengeProbes` on any other capability is invalid, and `httpOrigins` alone
does not grant challenge probe origins. All `challengeProbes` entries are
audited as `Cookie` permissions during installation and upgrades, and the
capability is never auto-granted to existing accounts on upgrade; pair it with
`flare.datasource.account-capabilities/v1` so saved accounts can negotiate it
without re-login. See [session challenge recovery](authentication.md#session-challenge-recovery-api-v2).

### Timelines and profile tabs

| Field | Timeline default | Profile-tab default |
| --- | --- | --- |
| `id`, `title` | Required ID and manifest text | Required ID and manifest text |
| `icon` | `"Home"` | `"Profile"` |
| `display` | `"List"` | `"List"` |
| `parameters` | `{}` | `{}` |
| `defaultForNewAccount` | `false` | Not a profile-tab field |
| `selfOnly` | Not a timeline field | `false` (when `true`, shown only on the signed-in account's own profile) |

IDs must be unique within each list. At least one declared timeline must have
`defaultForNewAccount: true`. `display` is `List` or `Grid`, not lowercase.
`tabCatalog.page` still requires a static timeline and `timeline.page`.

The API v2 [temporary page capability](capabilities.md#api-v2-temporary-timeline-pages)
is independent: `timelinePage.load` does not require `timelines`, `timeline.page`
or `tabCatalog`. Keep the plugin's ordinary displayable entry capability and
declare a post/quote navigation target for the temporary page.

Icons use these Host semantic names:
`Home`, `Notification`, `Search`, `Profile`, `Local`, `World`, `Featured`,
`Bookmark`, `Heart`, `List`, `Messages`, `Channel`, `Like`, `Repost`, `Reply`,
`Delete`, `Follow`, `Block`, `Mute`, `Info`, `Settings`. The platform icon itself is the
package's `assets/icon.<extension>` (PNG, JPEG, WebP, GIF or ICO), not one of these names.

#### Default and manually added tabs

When a new account with timeline access is added, Flare adds every timeline with
`defaultForNewAccount: true` in manifest order. The first default is also the
account's main timeline. Multiple defaults are supported; other static timelines
and dynamic `tabCatalog.page` entries remain available for manual addition.

Default tabs follow the same presentation convention as built-in platforms on
Android, iOS, native macOS and Compose Desktop:

| Where the tab appears | Title | Icon |
| --- | --- | --- |
| First automatically added default | Localized `platform.name` | Packaged platform icon |
| Other automatically added defaults | Declared timeline `title` | Packaged platform icon |
| Default timeline in the manual-add list | Declared timeline `title` | Packaged platform icon |
| Other timelines in the manual-add list | Declared timeline `title` | Declared timeline `icon` |

Keep functional titles such as Home, Discover or Bookmarks in the timeline
declarations; Flare supplies the platform name for the first automatic tab.
The declared semantic `icon` is not used for default timelines in these lists.
Timeline IDs, parameters and `List`/`Grid` presentation are unchanged by these rules.
Profile tabs continue to use their own declared titles and icons.

Automatic addition happens only when creating an account. Signing in again or
updating/reloading a plugin does not recreate existing tabs or overwrite saved
names, icons, ordering or user customizations. Updated declarations apply to
newly added tabs.

### Search tabs (API v2)

Declare `platform.searchTabs` together with `flare.datasource.search/v1` operation
`searchPage` on Host API v2. Declaring one without the other fails validation.

| Field | Required / default | Contract |
| --- | --- | --- |
| `id` | Required | Unique identifier within `searchTabs`, `[A-Za-z][A-Za-z0-9_.-]{0,127}` |
| `title` | Required | Manifest text (literal or localized `{ key, fallback }`) |
| `kind` | Required | One of `"timeline"`, `"gallery"`, `"users"`, `"hashtags"` |
| `filter` | Omitted or `null` | Optional single filter group `{ "options": [{ "id", "title" }], "defaultOptionId" }` (`1..32` unique option IDs; `defaultOptionId` must match an option) |
| `parameters` | `{}` | Up to 32 string key-value pairs copied into `request.page.parameters` on every `searchPage` call |

`searchTabs` entries do not accept extra fields (such as `showAllImagesInGallery`).
All localized keys in tab titles and filter option titles must exist in the default
locale catalog.

### Login methods

Each method has required `id`, `interaction`, `title`; optional `description`;
`fields` defaults to `[]`; `cookie` is omitted except for WebCookie.

| Interaction | Required registration | Configuration |
| --- | --- | --- |
| `OAuth` | `login.<id>.begin`, `.resume` | No fields or Cookie configuration |
| `Password` | `login.<id>.begin` | At least one field |
| `CredentialImport` | `login.<id>.begin` | At least one field |
| `Form` | `login.<id>.begin` | At least one field |
| `WebCookie` | `login.<id>.begin`, `.check` | Cookie configuration; no fields |
| `QrCode` | `login.<id>.begin`, `.poll` | API v2 with QR support. No fields or Cookie configuration. |

Fields require `id`, `type`, `label`; `placeholder` is optional and `required`
defaults to true. Label/placeholder use manifest text. Field types are `Text`,
`Username`, `Password`, `Otp`, `Secret`. These select Host controls; the plugin
still validates credentials against the website. The form Host accepts at most
32 submitted fields, each up to 16384 characters, with only declared field IDs.

Cookie configuration contains `startUrl` and `probes`. Each probe has `url` and
`cookies: [{ "name": "session", "required": true }]`. There must be 1..16
probes and 1..32 requirements per probe, without duplicate Cookie names within a
probe. Cookie start/probe URLs use an approved HTTPS origin, or the special
`$accountOrigin` prefix. That prefix is resolved in Cookie and Deep Link manifest
configuration; it is not a general string interpolation facility for plugin code.
See the [complete login recipes](authentication.md).

### Compose defaults

Declare `flare.datasource.compose/v2` for typed `compose.publish` references.
Existing `compose/v1` packages remain supported with `replyTo`, implicit new/reply
modes and no quote controls. Their composeDefaults do not require supportedTypes.
The table below describes v2; v1 retains the other limits and optional sections.

| Field | Shape and defaults |
| --- | --- |
| `supportedTypes` | Required nonempty set of `new`, `reply`, `quote`; declare only modes the handler implements |
| `text` | Optional `{ "maxLength": 500 }`; limit 1..1000000 |
| `media` | Optional object; required `maxCount` (0..100), `maxBytes` (1..1073741824) |
| `media.minCountForNew` | Default 0, between 0 and maxCount |
| `media.supportedMimeTypes` | Default `[]`; up to 128 MIME patterns, including `image/*` |
| `media.altTextMaxLength` | Default 1500, range 0..100000 |
| `media.canSensitive` | Default true |
| `visibility` | Optional `{ "allowed": ["public"], "default": "public" }`; default must be allowed |
| `contentWarning` | Default false |
| `poll` | Optional `{ "maxOptions": 4 }`, range 2..100 |
| `language` | Optional `{ "maxCount": 1 }`, range 1..32 |

Legacy visibility values are `public`, `unlisted`, `followers`, `direct`, and `channel`. Describe what
the website actually supports. Login may return an instance config. When both sides define a section, the Host
uses the stricter limits, intersects visibility/MIME constraints, and rejects
empty intersections. When only one side defines an optional section, that section
is retained; omission is not a prohibition. Content-warning support requires
both sides when both configs exist. Implement every resulting enabled field in
`compose.publish`; see [compose](recipes.md#compose).

Login must also include supportedTypes when returning a compose config. Its
intersection with manifest supportedTypes must be nonempty; login cannot enable
an undeclared mode. `media.minCountForNew` also applies to quotes. Only replies
are exempt from the minimum attachment count.

Declare `flare.datasource.compose/v3` and implement `composeV3.publish` for
`friends` (friends only) and `selfOnly` (only the author). Supply the usual
compose settings as `platform.composeDefaultsV3`, including a visibility
object. For example, a platform that supports both private audiences can use

```json
{
  "supportedTypes": ["new"],
  "visibility": { "allowed": ["friends", "selfOnly"], "default": "selfOnly" }
}
```

Login must negotiate `flare.datasource.compose/v3`. It can narrow the manifest
settings with `composeConfigV3`. Accounts established on a Host that lacks v3
can log in again on a supporting Host to negotiate it. The service receives
the selected audience in `request.visibility` and must enforce its exact
meaning on the website.

For legacy publishing from the same package, declare and negotiate
`flare.datasource.compose/v2` as well, with its own explicit
`composeDefaults.visibility`. Use `composeConfig` for any per-account narrowing
of that legacy config. A package with only v3 can still provide timelines on
older additive Hosts.

## Frequent invalid combinations

- Timeline capability without a static/default timeline.
- A profile tab without the profile timeline operation.
- Declaring `platform.searchTabs` without `searchPage`, or `searchPage` without `platform.searchTabs`.
- Declaring `flare.datasource.account-edit/v1` without `flare.datasource.profile/v1`.
- Compose capability without compose defaults, or defaults without the capability.
- An empty `operations` object for `flare.datasource.search/v1`.
- A login method ID that differs from the corresponding `login` object key.
- Localized manifest keys absent from the default catalog.
- Extra root properties such as `author`, `homepage`, `entry`, or a trust badge:
  API v1/v2 define no such manifest fields; put human-facing information in README.

For `platformExtension` targets (including other plugins' platforms), action IDs,
optional per-action `platformIds`, daily timezones and account authorization,
read [existing-platform actions](platform-extensions.md). Extensions require Host API v2.

Account-only `flare.datasource.account-capabilities/v1` declares `negotiate` on
runtime APIs 1 and 2. It adds no permissions and enables optional
[capability renegotiation without login](authentication.md#account-capability-renegotiation).

## Timeline processor

Declare `timelineProcessor` on Host API v2 and register `defineFlareTimelineProcessorPlugin({ processBatch })`
in `plugin.js`. See [timeline post processing](../ABI.md#timeline-post-processing) for the Wire contract.

| Field | Default | Contract |
| --- | --- | --- |
| `apiVersion` | `1` | Timeline processor interface version, currently `1` |
| `maxBatchSize` | `20` | Integer `1..50` controlling maximum posts sent per `processBatch` call |
| `filter` | Omitted or `null` | Optional native pre-filter; when omitted, all posts are eligible |
| `filter.containsAny` | `[]` | `0..32` non-blank case-insensitive substrings, each at most 256 UTF-8 bytes |
| `filter.regex` | Omitted or `null` | Non-blank pattern up to 512 characters. Use portable literals, character classes, anchors, alternation and repetition. Shorthand classes and word boundaries use the ASCII rules below. Apple limits each match to 10 ms. |
| `filter.linkHosts` | `[]` | `0..32` canonical lowercase hostnames (no scheme, port, or leading/trailing dot); matches exact host or subdomains |
| `filter.requireLinks` | `false` | When `true`, requires at least one HTTPS link on the post or preview card |
| `cache.storageNamespaces` | `null` | Watch changes to `0..16` distinct storage namespaces, or all namespaces when `null`. Writes made by this plugin’s `processBatch` preserve its timeline cache. Settings and other invocation methods invalidate it when they change a watched namespace. |

All non-empty fields inside `filter` combine with logical AND.

`\d` matches `[0-9]`, `\w` matches `[A-Za-z0-9_]`, and `\s` matches space, tab, line feed, form feed or carriage return.
`\D`, `\W` and `\S` match their complements. Word boundaries (`\b` and `\B`) use that same ASCII word alphabet.
POSIX classes such as `[[:digit:]]` also use ASCII ranges. To match decimal digits in all scripts, use `\p{Nd}`.
For example, `^\d+$` matches `42` and `^\p{Nd}+$` matches both `42` and `٤٢`.
