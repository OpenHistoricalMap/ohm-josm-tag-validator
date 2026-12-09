---
name: apply-ohm-server-gate
description: Add OhmServerGate to a JOSM plugin so its validators are silent when the current JOSM instance isn't connected to an OpenHistoricalMap server. Probes the current JOSM API at invocation time rather than freezing a point-in-time implementation — if JOSM has evolved how plugins read the server URL or hook into test lifecycle, adapt accordingly.
---

# Apply OHM server-URL gate

Invoke this skill in an OHM-adjacent JOSM plugin repo to add server-URL gating. The plugin will produce no validator findings when the user has JOSM connected to a non-OHM server (like vanilla OSM), matching the user convention established in `ohm-josm-tag-validator` v0.10.0 (issue #36).

**Target repos** (as of 2026-12): `OHM_Time_Filter`, `OHM_Chronology_Inspector`, `OHM_Imagery_Helper`. Plus any future OHM plugin that fires validator warnings. This skill was first applied to `ohm-josm-tag-validator` itself.

**Note on cross-repo usage:** this skill lives in `ohm-josm-tag-validator/.claude/skills/`. To apply in another plugin repo, either:
1. Copy this file to that repo's `.claude/skills/apply-ohm-server-gate.md` first, OR
2. Promote to user-global at `~/.claude/skills/` if you expect multiple OHM plugins to need it.

## What to do when invoked

### 1. Verify we're in a JOSM plugin repo

Check:
- `build.xml` exists at repo root
- `src/org/openstreetmap/josm/plugins/<pluginpackage>/` exists
- MANIFEST attributes in `build.xml`: `Plugin-Class`, `Plugin-Description`, `Plugin-Mainversion`
- Repo name or MANIFEST describe it as OHM-related (look for `openhistoricalmap` references)

If not a JOSM plugin repo, stop and explain.

### 2. Check for existing gate implementation

Search for `OhmServerGate` in the source tree. If present, stop — the gate is already installed. If present but the user wants to update it, explain the current state and ask.

### 3. Probe current JOSM API

**This is the critical step that makes the skill change-resistant.** Don't blindly copy the gate code from `ohm-josm-tag-validator`; verify the APIs it depends on are still current in this JOSM core checkout.

Check these APIs in JOSM core (likely at `./core/src/` in a dev checkout, or via source browser if no local JOSM):

- `org.openstreetmap.josm.spi.preferences.Config.getPref().get(String key, String def)` — the preference read path. This has been stable for years.
- `org.openstreetmap.josm.data.validation.Test.startTest(ProgressMonitor pm)` — the hook we use to cache gate state.
- `org.openstreetmap.josm.data.osm.{Node,Way,Relation}` with `Test.visit(...)` methods.
- The `osm-server.url` preference key — verify it's still what JOSM writes/reads for the configured server.

If any API has moved (e.g., preference interface replaced, Test base class renamed), **adapt the generated code accordingly rather than copying stale snippets.**

### 4. Create `OhmServerGate.java`

In the plugin's root package (parallel to `OhmTagsPlugin.java` or equivalent), create:

```java
// License: GPL v2 or later. For details, see LICENSE file.
package org.openstreetmap.josm.plugins.<pluginpackage>;

import java.net.URI;
import java.net.URISyntaxException;

import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.tools.Logging;

/**
 * Runtime gate: should OHM-specific plugin rules fire for the currently
 * configured OSM API server?
 *
 * ... (see ohm-josm-tag-validator/src/.../OhmServerGate.java for the
 *      canonical reference implementation; copy its javadoc verbatim
 *      unless the JOSM API probe in step 3 required adaptations)
 */
public final class OhmServerGate {
    private OhmServerGate() {}

    private static final String OHM_HOST_SUFFIX = "openhistoricalmap.org";

    public static boolean isOhmServer() {
        try {
            String serverUrl = Config.getPref().get("osm-server.url", "");
            if (serverUrl == null || serverUrl.isEmpty()) return false;
            String host;
            try {
                host = new URI(serverUrl).getHost();
            } catch (URISyntaxException e) {
                Logging.trace(e);
                return false;
            }
            if (host == null) return false;
            host = host.toLowerCase();
            return host.equals(OHM_HOST_SUFFIX) || host.endsWith("." + OHM_HOST_SUFFIX);
        } catch (RuntimeException e) {
            Logging.trace(e);
            return false;
        }
    }
}
```

Semantics:
- Empty / unset pref → closed (JOSM default is vanilla OSM; empty means "no explicit choice", which for safety means not OHM)
- Hostname parsed via `java.net.URI`, matched as suffix (so `api.openhistoricalmap.org`, `www.staging.openhistoricalmap.org`, `overpass-api.openhistoricalmap.org` all match; `openhistoricalmap.org.evil.com` doesn't)
- Any exception → closed (fail-closed so a broken gate doesn't dump noise on vanilla-OSM users)

### 5. Integrate into each Test subclass

Grep for `extends Test` in the plugin's source. For each match:

1. Add import: `import org.openstreetmap.josm.plugins.<pluginpackage>.OhmServerGate;`
2. Add import if needed: `import org.openstreetmap.josm.gui.progress.ProgressMonitor;`
3. Add instance field: `private boolean gateClosed;` (under existing fields or in a new section labeled "Server-URL gate state")
4. Override `startTest` — if it already exists, add the gate line to its body; if not, add the method:
   ```java
   @Override
   public void startTest(ProgressMonitor pm) {
       super.startTest(pm);
       gateClosed = !OhmServerGate.isOhmServer();
   }
   ```
5. For each `@Override public void visit(Node|Way|Relation x)` method, add the guard as the first statement:
   ```java
   if (gateClosed) return;
   ```
6. If the Test uses `endTest()` to run deferred pairwise checks (like `BoundaryTest`'s polygon-overlap pass), guard those too:
   ```java
   if (!gateClosed) runPairwiseCheck();
   ```

### 6. Bootstrap the test harness

Grep for the plugin's regression harness (usually `test/RunTests.java` or similar, or a JUnit-driven test runner). Add near the top of `main` or the test's `@BeforeAll`:

```java
Config.getPref().put("osm-server.url", "https://api.openhistoricalmap.org/api");
```

Comment: "Issue #36 (ohm-josm-tag-validator v0.10.0+): tests short-circuit when server isn't OHM. Set the pref explicitly so headless tests exercise all rules. Server-URL behavior is runtime-only; smoke-test in JOSM for release verification."

### 7. Update plugin docs

Add a section to the plugin's `CLAUDE.md` (if it exists) or `README.md` documenting the gate: user-visible meaning (plugin silent on non-OHM) + developer-facing note (how to update the gate if JOSM evolves).

Add a top-level note to the plugin's `docs/MESSAGES.md` (if it exists) stating the gate's behavior, mirroring `ohm-josm-tag-validator/docs/MESSAGES.md`'s "Server-URL gate" section.

### 8. Verify

```bash
ant compile   # must succeed
ant test      # regression suite must stay green (harness bootstrap sets OHM URL)
```

Then write a short scratch `UrlMatchProbe.java` that overrides the pref to several URLs and confirms `OhmServerGate.isOhmServer()` returns the expected value. At minimum verify:

- `https://api.openhistoricalmap.org/api` → true
- `https://www.staging.openhistoricalmap.org/api` → true
- `https://api.openstreetmap.org/api` → false
- `""` → false
- `https://api.openhistoricalmap.org.evil.com/api` → false (hostname-suffix check, not substring)

Delete the scratch probe after verifying.

### 9. Report back

Summarize what changed:
- OhmServerGate.java added
- N test classes guarded
- Harness bootstrap updated
- Docs updated

Note that smoke-test in JOSM is still needed (toggle server URL between OHM and OSM; confirm findings appear/disappear).

## Gotchas

- **Don't read the server URL via `OsmApi.getOsmApi().getServerUrl()`.** `OsmApi` requires `Config.getUrls()` to be initialized, which is unreliable in headless tests. Read `Config.getPref().get("osm-server.url", "")` directly. The pref IS the ground truth.
- **Empty pref = JOSM default = vanilla OSM.** An unset `osm-server.url` means the user is on JOSM's default, which is vanilla OSM. Return false (gate closed), not true. The "fail-open on empty" mistake tripped up v0.10.0's first ship.
- **Tag at HEAD before release.** Any doc or build.xml commit after the tag makes the JAR's `Plugin-Version` get stamped with `vX.Y.Z-N-gSHA`. Move the tag to HEAD before user pushes.
- **Hostname parse, not substring match.** `.contains("openhistoricalmap.org")` matches lookalike domains like `api.openhistoricalmap.org.evil.com`. Use `java.net.URI.getHost()` + suffix match.

## Reference implementation

`ohm-josm-tag-validator` (GitHub: OpenHistoricalMap/ohm-josm-tag-validator), v0.10.0 forward:
- `src/org/openstreetmap/josm/plugins/ohmtags/OhmServerGate.java` — the utility
- `src/org/openstreetmap/josm/plugins/ohmtags/validation/BoundaryTest.java` — full integration pattern (startTest, endTest, visit × 3)
- `src/org/openstreetmap/josm/plugins/ohmtags/validation/DateTagTest.java` — alternative integration using fully-qualified names (if the plugin avoids extra imports)
- `test/RunTests.java` — pref bootstrap
- `docs/MESSAGES.md` — top-level gate documentation section
