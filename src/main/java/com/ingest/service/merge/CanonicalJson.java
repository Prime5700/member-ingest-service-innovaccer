package com.ingest.service.merge;

import java.util.Map;
import java.util.TreeMap;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON with object keys sorted at every level and no whitespace. Two records that differ
 * only in key order or formatting get the same text, and so the same content hash.
 */
public final class CanonicalJson {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private CanonicalJson() {
	}

	public static String of(JsonNode node) {
		StringBuilder out = new StringBuilder();
		write(node, out);
		return out.toString();
	}

	private static void write(JsonNode node, StringBuilder out) {
		if (node.isObject()) {
			Map<String, JsonNode> sorted = new TreeMap<>();
			for (Map.Entry<String, JsonNode> e : node.properties()) {
				sorted.put(e.getKey(), e.getValue());
			}
			out.append('{');
			boolean first = true;
			for (Map.Entry<String, JsonNode> e : sorted.entrySet()) {
				if (!first) {
					out.append(',');
				}
				first = false;
				out.append(JSON.writeValueAsString(e.getKey())).append(':');
				write(e.getValue(), out);
			}
			out.append('}');
		}
		else if (node.isArray()) {
			out.append('[');
			boolean first = true;
			for (JsonNode item : node.values()) {
				if (!first) {
					out.append(',');
				}
				first = false;
				write(item, out);
			}
			out.append(']');
		}
		else {
			out.append(JSON.writeValueAsString(node));
		}
	}

}
