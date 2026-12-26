# Bluesky API generation

This module replaces the pre-generated Ozone `bluesky` artifact with the APIs and
models used by Flare. Lexicons use the upstream `sh.christian.ozone:lexicons`
release from the version catalog. The generator and OAuth/runtime libraries
continue to use the `moe.tlaster.ozone` fork's SNAPSHOT versions. The generator and
Lexicon artifacts are build dependencies only.

`lexicon-roots.txt` lists the lexicon definitions directly used by Flare API calls,
records, tokens, and models (entries without `#def` resolve to `#main`).
`lexicon-pruning.json` declaratively prunes unused optional fields (`omitProperties`),
unhandled open-union branches (`keepUnionRefs`), and passthrough unions
(`replaceWithUnknown` / `replaceWithUnknownArray`, e.g. `getPreferences`/`putPreferences`
so unknown preferences round-trip losslessly as `JsonContent` during `putPreferences`).
The `selectLexicons` task applies `lexicon-pruning.json`, traces `ref` and `refs`
recursively at definition granularity (`nsid#def`), and writes only reachable
definitions into `build/selected-lexicons`. Missing schemas, definitions, fields,
or union members fail the build loudly. String `knownValues` are not model dependencies.

Ozone generates Kotlin sources under `build/generated/lexicons`, including the
matching `XrpcSerializersModule`. Unknown union members and enum values retain the
same fallback behavior as the original SDK (`Unknown(JsonContent)` / `Unknown(String)`).
Generated sources are not committed. The module explicitly uses the application's
client and serialization versions.

To add an API, record type, or previously pruned field/union branch, update
`lexicon-roots.txt` / `lexicon-pruning.json` and run:

```sh
./gradlew :social:bluesky:api:generateLexicons :social:bluesky:jvmTest
```

Update the upstream Lexicon version when adding schemas unavailable in the current
artifact. A changed subset can alter generated names for formerly ambiguous API
methods; adjust callers when necessary.

Keep this module as an `implementation` dependency of `:social:bluesky` and out of
the Apple framework's export list, so unused generated declarations can be removed.
OAuth and the Ozone runtime libraries remain separate dependencies.
