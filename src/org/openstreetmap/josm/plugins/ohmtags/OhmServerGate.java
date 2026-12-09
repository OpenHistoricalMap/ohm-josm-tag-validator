// License: GPL v2 or later. For details, see LICENSE file.
package org.openstreetmap.josm.plugins.ohmtags;

import java.net.URI;
import java.net.URISyntaxException;

import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.tools.Logging;

/**
 * Runtime gate: should the OHM validator rules fire for the currently
 * configured OSM API server?
 *
 * <p>The plugin's rules check OHM-specific tagging conventions (EDTF date
 * formats, chronology relations, start_date/end_date boundary semantics)
 * that don't apply to vanilla OpenStreetMap features. When an editor
 * connects JOSM to {@code api.openstreetmap.org} to do regular OSM work,
 * the OHM warnings become pure noise.
 *
 * <p>This gate reads the current OSM API server URL and returns true only
 * when the host matches an OpenHistoricalMap deployment (including
 * production, staging, and overpass variants). Each OHM test class caches
 * the result in {@code startTest} and short-circuits its {@code visit}
 * methods when the gate is closed.
 *
 * <p>Design: the gate is <b>hard</b> — there's no user preference to
 * override it. On an OHM server, all rules run; on anything else, all
 * rules are silent. Issue #36, v0.10.0+.
 *
 * <p><b>Fail-open:</b> if reading the server URL throws for any reason,
 * the gate returns true (rules run). An unexpected JOSM-internals failure
 * shouldn't silently disable the plugin on users who are genuinely on OHM.
 *
 * <p><b>Regression harness:</b> {@code test/RunTests.java} explicitly sets
 * {@code osm-server.url} to an OHM URL before running so the headless
 * harness continues exercising all rules. The gate is runtime-only;
 * server-URL behavior must be smoke-tested in a real JOSM instance.
 */
public final class OhmServerGate {

    private OhmServerGate() {}

    /**
     * Hostname suffix of OHM deployments. Matched via hostname parse
     * (case-insensitive): a URL's host must equal this exactly or end
     * with {@code "." + OHM_HOST_SUFFIX}. Covers production
     * ({@code api.*}, {@code www.*}), staging ({@code staging.*},
     * {@code www.staging.*}), and overpass ({@code overpass-api.*})
     * variants without matching lookalike domains (e.g.
     * {@code openhistoricalmap.org.evil.com}) or strings embedded in
     * query parameters.
     */
    private static final String OHM_HOST_SUFFIX = "openhistoricalmap.org";

    /**
     * Returns true if the currently configured OSM API server URL is an
     * OHM deployment and OHM-specific validator rules should fire.
     *
     * <p>Reads the {@code osm-server.url} preference directly rather than
     * going through {@link org.openstreetmap.josm.io.OsmApi#getOsmApi()} —
     * the latter depends on {@code Config.getUrls()} being initialised,
     * which isn't guaranteed in the headless regression harness. The pref
     * itself is the ground truth for what server JOSM's talking to; OsmApi
     * just reads it.
     *
     * <p><b>Empty / unset pref → gate closed.</b> JOSM's "default" server
     * selection in Preferences → Connection Settings REMOVES the explicit
     * {@code osm-server.url} entry (it falls back on
     * {@code Config.getUrls().getDefaultOsmApiUrl()}, which is vanilla
     * OSM). So an unset pref means the user is on vanilla OSM, not OHM.
     * Returning true here would silently enable OHM validation on OSM,
     * which is exactly the noise #36 wanted to kill.
     *
     * <p>Fail-closed on exception: if reading the pref throws, return
     * false (rules silent). Preferable to failing open because an
     * unexpected failure shouldn't dump noise onto a vanilla-OSM user.
     */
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
