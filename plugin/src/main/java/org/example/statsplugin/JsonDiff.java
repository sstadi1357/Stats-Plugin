package org.example.statsplugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Iterator;
import java.util.Map;

/**
 * Builds a minimal patch describing what changed between two snapshots.
 *
 * Rules:
 *  - Objects are walked recursively; only sub-fields whose values differ end up
 *    in the result. A key present in {@code prev} but missing from {@code curr}
 *    is emitted as an explicit JSON null so clients know to delete it (this is
 *    how player-disconnects are signalled in the players.list map).
 *  - Arrays and scalars are compared by value: send the new value if it differs,
 *    otherwise omit. We don't try to compute array sub-diffs — the schema keeps
 *    rapidly-changing collections (like the player roster) in object form so we
 *    get per-entry diffs for free.
 *
 * Returns {@code null} when nothing changed.
 */
final class JsonDiff {

    private JsonDiff() {}

    static ObjectNode diff(JsonNode prev, JsonNode curr, ObjectMapper mapper) {
        if (!(prev instanceof ObjectNode) || !(curr instanceof ObjectNode)) {
            return null;
        }
        return diffObject((ObjectNode) prev, (ObjectNode) curr, mapper);
    }

    private static ObjectNode diffObject(ObjectNode prev, ObjectNode curr, ObjectMapper mapper) {
        ObjectNode out = mapper.createObjectNode();

        Iterator<Map.Entry<String, JsonNode>> it = curr.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String key = e.getKey();
            JsonNode currVal = e.getValue();
            JsonNode prevVal = prev.get(key);

            if (prevVal == null) {
                out.set(key, currVal);
                continue;
            }
            if (prevVal.equals(currVal)) {
                continue;
            }
            if (prevVal.isObject() && currVal.isObject()) {
                ObjectNode sub = diffObject((ObjectNode) prevVal, (ObjectNode) currVal, mapper);
                if (sub != null && !sub.isEmpty()) {
                    out.set(key, sub);
                }
            } else {
                out.set(key, currVal);
            }
        }

        Iterator<String> prevNames = prev.fieldNames();
        while (prevNames.hasNext()) {
            String key = prevNames.next();
            if (!curr.has(key)) {
                out.putNull(key);
            }
        }

        return out.isEmpty() ? null : out;
    }
}
