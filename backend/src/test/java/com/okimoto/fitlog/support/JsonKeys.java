package com.okimoto.fitlog.support;

import java.util.Map;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

/**
 * JSON のキーの道のり（{@code exercises[].sets[].weightKg} の形）を集める。健康情報の許可リスト（docs/test-plan.md
 * 4.2）で、応答のキーが「出してよいキーの一覧」と完全に同じかを比べるのに使う。 値が null でもキーがあれば道のりに入る
 */
public final class JsonKeys {

  private JsonKeys() {}

  public static TreeSet<String> paths(JsonNode node) {
    TreeSet<String> paths = new TreeSet<>();
    collect(node, "", paths);
    return paths;
  }

  private static void collect(JsonNode node, String prefix, TreeSet<String> paths) {
    if (node.isObject()) {
      for (Map.Entry<String, JsonNode> field : node.properties()) {
        String path = prefix.isEmpty() ? field.getKey() : prefix + "." + field.getKey();
        paths.add(path);
        collect(field.getValue(), path, paths);
      }
    } else if (node.isArray()) {
      for (JsonNode element : node) {
        collect(element, prefix + "[]", paths);
      }
    }
  }
}
