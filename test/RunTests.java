import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.projection.ProjectionRegistry;
import org.openstreetmap.josm.data.projection.Projections;
import org.openstreetmap.josm.data.validation.Test;
import org.openstreetmap.josm.data.validation.TestError;
import org.openstreetmap.josm.gui.progress.NullProgressMonitor;
import org.openstreetmap.josm.io.OsmReader;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.spi.preferences.MemoryPreferences;
import org.openstreetmap.josm.tools.I18n;

import org.openstreetmap.josm.plugins.ohmtags.validation.BoundaryTest;
import org.openstreetmap.josm.plugins.ohmtags.validation.ChronologyTest;
import org.openstreetmap.josm.plugins.ohmtags.validation.DateTagTest;
import org.openstreetmap.josm.plugins.ohmtags.validation.TagConsistencyTest;

/**
 * Standalone regression harness. Loads one or more OSM files, runs both
 * validator tests against each, and prints one line per finding:
 *
 *   SEVERITY  TYPE/ID  TITLE  DESCRIPTION
 *
 * For every finding that carries a non-null fix command, the harness also
 * executes the fix against a snapshot of the affected primitives, records
 * the resulting tag diff, and emits a second line prefixed with {@code X}:
 *
 *   X  TYPE/ID  TITLE  key1: "before"->"after" | key2: null->"new"
 *
 * The fix is rolled back via {@code Command.undoCommand()} so each finding
 * is verified in isolation against the pre-fix DataSet state. A thrown
 * exception during fix execution or undo crashes the harness (non-zero
 * exit) — that's a real defect in the validator.
 *
 * If no files are given on the command line, defaults to
 * {@code test/test_data.osm} and {@code test/crasher_braces.osm}. Findings
 * and fix verifications from all fixtures are merged and sorted before
 * printing, so the output is deterministic and suitable for golden-file
 * diffing. The sort keeps X lines directly after their matching finding
 * (E, W, O all sort before X).
 *
 * Exit 0 on success (findings in the data are expected). Non-zero means the
 * harness itself crashed, or a fix command threw.
 */
public class RunTests {

    public static void main(String[] args) throws Exception {
        // Minimal JOSM bootstrap — enough for headless validation.
        Config.setPreferencesInstance(new MemoryPreferences());
        I18n.set("en");
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:4326"));

        // Issue #36 (v0.10.0+): tests short-circuit when the OSM API server
        // isn't an OHM deployment. Set the pref to an OHM URL here so the
        // regression harness exercises all rules. Behavior for non-OHM
        // servers is runtime-only and must be smoke-tested in JOSM.
        Config.getPref().put("osm-server.url", "https://api.openhistoricalmap.org/api");

        String[] osmFiles = args.length > 0 ? args : new String[] {
            "test/test_data.osm",
            "test/crasher_braces.osm"
        };

        List<String> lines = new ArrayList<>();

        for (String osmFile : osmFiles) {
            DataSet ds;
            try (InputStream in = new FileInputStream(osmFile)) {
                ds = OsmReader.parseDataSet(in, NullProgressMonitor.INSTANCE);
            }

            // Fresh test instances per fixture so error state doesn't leak
            // across files.
            List<Test> tests = Arrays.asList(
                new DateTagTest(),
                new ChronologyTest(),
                new TagConsistencyTest(),
                new BoundaryTest());

            for (Test test : tests) {
                test.startTest(NullProgressMonitor.INSTANCE);
                for (Node n : ds.getNodes()) test.visit(n);
                for (Way w : ds.getWays()) test.visit(w);
                for (Relation r : ds.getRelations()) test.visit(r);
                test.endTest();

                for (TestError e : test.getErrors()) {
                    Collection<? extends OsmPrimitive> prims = e.getPrimitives();
                    Stream<String> rows;
                    if (prims.isEmpty()) {
                        rows = Stream.of(formatLine(e, null));
                    } else {
                        rows = prims.stream().map(p -> formatLine(e, p));
                    }
                    rows.forEach(lines::add);

                    // Verify the autofix (if any) by executing against a
                    // snapshot and recording the tag diff. Rollback leaves
                    // the DataSet pristine for the next finding.
                    Command fix = e.getFix();
                    if (fix != null && !prims.isEmpty()) {
                        verifyFix(e, prims, fix, lines);
                    }
                }
            }
        }

        lines.stream().sorted().forEach(System.out::println);
        System.exit(0);
    }

    private static void verifyFix(TestError e,
                                  Collection<? extends OsmPrimitive> prims,
                                  Command fix,
                                  List<String> lines) {
        Map<Long, Map<String, String>> before = snapshotTags(prims);
        try {
            fix.executeCommand();
        } catch (RuntimeException rex) {
            throw new RuntimeException(
                "Fix execution failed for finding: " + e.getMessage(), rex);
        }
        Map<Long, Map<String, String>> after = snapshotTags(prims);
        try {
            fix.undoCommand();
        } catch (RuntimeException rex) {
            throw new RuntimeException(
                "Fix undo failed for finding: " + e.getMessage(), rex);
        }
        for (OsmPrimitive p : prims) {
            String diff = computeTagDiff(
                before.get(p.getUniqueId()),
                after.get(p.getUniqueId()));
            if (diff.isEmpty()) continue; // fix didn't touch this primitive
            lines.add(formatFixLine(e, p, diff));
        }
    }

    private static Map<Long, Map<String, String>> snapshotTags(
            Collection<? extends OsmPrimitive> prims) {
        Map<Long, Map<String, String>> snap = new HashMap<>();
        for (OsmPrimitive p : prims) {
            // Copy — p.getKeys() in JOSM returns a mutable view we don't own.
            snap.put(p.getUniqueId(), new LinkedHashMap<>(p.getKeys()));
        }
        return snap;
    }

    private static String computeTagDiff(Map<String, String> before,
                                         Map<String, String> after) {
        if (before == null) before = new HashMap<>();
        if (after == null)  after  = new HashMap<>();
        TreeSet<String> keys = new TreeSet<>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        List<String> parts = new ArrayList<>();
        for (String k : keys) {
            String b = before.get(k);
            String a = after.get(k);
            if (java.util.Objects.equals(b, a)) continue;
            parts.add(k + ": " + fmtVal(b) + "->" + fmtVal(a));
        }
        return String.join(" | ", parts);
    }

    private static String fmtVal(String v) {
        return (v == null) ? "null" : "\"" + v + "\"";
    }

    private static String formatFixLine(TestError e, OsmPrimitive p, String diff) {
        String primField = primAbbrev(p) + "/" + p.getId();
        return String.join("   ", "X", primField, e.getMessage(), diff);
    }

    private static String formatLine(TestError e, OsmPrimitive p) {
        String sev = e.getSeverity().name().substring(0, 1);
        String primField = (p == null) ? "-/-" : primAbbrev(p) + "/" + p.getId();
        String desc = (e.getDescription() != null) ? e.getDescription() : "";
        return String.join("   ", sev, primField, e.getMessage(), desc);
    }

    private static String primAbbrev(OsmPrimitive p) {
        switch (p.getType()) {
            case NODE:     return "n";
            case WAY:      return "w";
            case RELATION: return "r";
            default:       return p.getType().getAPIName();
        }
    }
}
