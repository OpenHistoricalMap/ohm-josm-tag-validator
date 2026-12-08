# Per-release notes

One Markdown file per release, starting with v0.9.3 (issue #46).

## Why this layout exists

`RELEASE_NOTES.md` accumulated ~1500 lines of long-form prose across 30+ releases. Most of that content duplicates per-commit messages and is easier to read release-by-release than in one scrolling file. Per-release files here hold the long-form narrative; `RELEASE_NOTES.md` is a terse Keep-a-Changelog-style index that links to the per-release detail.

## File shape

Each file is `vX.Y.Z.md` where `X.Y.Z` matches the git tag exactly (including the `v` prefix in the filename). The first line of the file must be the Markdown H1 title in the format:

```markdown
# vX.Y.Z — Short descriptive title
```

The rest of the file is the release body as it should appear on GitHub. `release.sh` uses the first line as the GitHub release title and everything after as the body.

## Backward compatibility

Historical releases (pre-v0.9.3) are not migrated — `RELEASE_NOTES.md` continues to carry their long-form sections. `release.sh` resolves notes in this order:

1. If `docs/releases/${VERSION}.md` exists → use it.
2. Else fall back to extracting the `# ${VERSION} — Title` section from `RELEASE_NOTES.md`.

Historical releases can be migrated into per-release files at any time (open #46 follow-up). No urgency.

## When you cut a new release

1. Create `docs/releases/vX.Y.Z.md` with the long-form body.
2. Prepend a short entry to `RELEASE_NOTES.md` under the top-level heading, linking to the per-release file (one-line or short bullet form; detail belongs in the per-release file).
3. Tag the commit `vX.Y.Z` and run `./release.sh`.
