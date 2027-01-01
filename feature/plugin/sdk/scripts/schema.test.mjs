import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import Ajv from "ajv";

const sdk = new URL("../skill/flare-plugin/", import.meta.url);
const schema = JSON.parse(readFileSync(new URL("manifest.schema.json", sdk), "utf8"));
const validate = new Ajv({ allErrors: true, strict: true }).compile(schema);
const fixtures = JSON.parse(readFileSync(new URL("fixtures/manifest-schema.json", import.meta.url), "utf8"));

function merge(base, patch) {
  base = base && typeof base === "object" && !Array.isArray(base) ? base : {};
  const result = { ...base };
  for (const [key, value] of Object.entries(patch)) {
    result[key] = value && typeof value === "object" && !Array.isArray(value)
      ? merge(base[key] ?? {}, value)
      : value;
  }
  return result;
}

test("draft-07 schema validates canonical manifests and every editor regression", (t) => {
  for (const path of [
    "assets/github-template/manifest.json",
    "examples/pixelfed/manifest.json",
    "examples/timeline-showcase/manifest.json",
    "examples/platform-extension/manifest.json",
    "examples/timeline-processor/manifest.json",
    "examples/manga-reader/manifest.json",
  ]) {
    assert.equal(validate(JSON.parse(readFileSync(new URL(path, sdk), "utf8"))), true, JSON.stringify(validate.errors));
  }
  for (const fixture of fixtures.cases) {
    const manifest = merge(fixtures.base, fixture.patch);
    const before = JSON.stringify(manifest);
    assert.equal(validate(manifest), fixture.schemaValid, `${fixture.name}: ${JSON.stringify(validate.errors)}`);
    assert.equal(JSON.stringify(manifest), before, "Schema validation must not change defaults or metadata");
  }
  t.diagnostic(`Verified ${fixtures.cases.length} manifest cases; semantic-only Host failures remain explicit`);
});

test("draft-07 schema validates v2 searchTabs, searchPage, and suggest rules", () => {
  const valid = {
    apiVersion: 2,
    id: "dev.example.search",
    version: "1.0.0",
    name: "Search Example",
    platform: {
      id: "SearchExample",
      name: "Search Example",
      capabilities: {
        "flare.datasource.search/v1": {
          operations: {
            searchPage: { directions: ["refresh", "older"] },
            suggest: {},
          },
        },
      },
      searchTabs: [
        {
          id: "posts",
          title: "Posts",
          kind: "timeline",
          filter: {
            options: [
              { id: "top", title: "Top" },
              { id: "latest", title: "Latest" },
            ],
            defaultOptionId: "top",
          },
          parameters: { scope: "all" },
        },
        { id: "media", title: "Media", kind: "gallery" },
        { id: "users", title: "Users", kind: "users" },
        { id: "tags", title: "Tags", kind: "hashtags" },
      ],
    },
  };
  assert.equal(validate(valid), true, JSON.stringify(validate.errors));

  const unknownKind = structuredClone(valid);
  unknownKind.platform.searchTabs[0].kind = "videos";
  assert.equal(validate(unknownKind), false, "unknown search tab kind must fail");

  const withShowAllImages = structuredClone(valid);
  withShowAllImages.platform.searchTabs[1].showAllImagesInGallery = true;
  assert.equal(validate(withShowAllImages), false, "showAllImagesInGallery must fail");

  const v1WithSearchTabs = structuredClone(valid);
  v1WithSearchTabs.apiVersion = 1;
  assert.equal(validate(v1WithSearchTabs), false, "apiVersion 1 with searchTabs/searchPage/suggest must fail");

  const searchPageWithoutTabs = structuredClone(valid);
  delete searchPageWithoutTabs.platform.searchTabs;
  assert.equal(validate(searchPageWithoutTabs), false, "searchPage without searchTabs must fail");

  const tabsWithoutSearchPage = structuredClone(valid);
  delete tabsWithoutSearchPage.platform.capabilities["flare.datasource.search/v1"].operations.searchPage;
  assert.equal(validate(tabsWithoutSearchPage), false, "searchTabs without searchPage must fail");
});
