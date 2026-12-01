package com.okimoto.fitlog.template.repository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * テンプレート一覧の1件（A-40。S-14 の表示に使う）。
 *
 * @param exerciseNames 種目の名前（並び順のとおり。種目がなければ空）
 */
public record TemplateSummary(
    long id, String name, OffsetDateTime updatedAt, List<String> exerciseNames) {}
