package com.okimoto.fitlog.template.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.common.calc.JapanTime;
import com.okimoto.fitlog.template.repository.TemplateDetail;
import com.okimoto.fitlog.template.repository.TemplateSummary;
import com.okimoto.fitlog.template.service.TemplateInput;
import com.okimoto.fitlog.template.service.TemplateService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** テンプレートの API（docs/api.md A-40〜A-44。形は「Template」「TemplateSummary」） */
@RestController
@RequestMapping("/api/templates")
public class TemplateController {

  private final TemplateService templateService;

  public TemplateController(TemplateService templateService) {
    this.templateService = templateService;
  }

  /**
   * テンプレート一覧の1件（S-14）。
   *
   * @param exerciseNames 種目の名前（並び順のとおり）
   * @param exerciseCount 種目の数（0 なら画面は「種目がありません」と出し、「使う」を押せなくする）
   */
  public record SummaryResponse(
      long id,
      String name,
      OffsetDateTime updatedAt,
      List<String> exerciseNames,
      int exerciseCount) {

    static SummaryResponse from(TemplateSummary summary) {
      return new SummaryResponse(
          summary.id(),
          summary.name(),
          JapanTime.of(summary.updatedAt()),
          summary.exerciseNames(),
          summary.exerciseNames().size());
    }
  }

  /** テンプレート1件。セットの値は kg・km・秒（記録の詳細と同じ。自己ベストの印はない） */
  public record TemplateResponse(
      long id,
      String name,
      OffsetDateTime createdAt,
      OffsetDateTime updatedAt,
      List<TemplateExercise> exercises) {

    /** テンプレートの種目 */
    public record TemplateExercise(
        long exerciseId,
        String name,
        String bodyPart,
        String recordType,
        boolean isRunning,
        List<TemplateSet> sets) {}

    /** セット（kg・km・秒） */
    public record TemplateSet(
        BigDecimal weightKg, Integer reps, Integer durationSec, BigDecimal distanceKm) {}

    static TemplateResponse from(TemplateDetail detail) {
      return new TemplateResponse(
          detail.id(),
          detail.name(),
          JapanTime.of(detail.createdAt()),
          JapanTime.of(detail.updatedAt()),
          detail.exercises().stream()
              .map(exercise ->
                  new TemplateExercise(
                      exercise.exerciseId(),
                      exercise.name(),
                      exercise.bodyPart(),
                      exercise.recordType(),
                      exercise.isRunning(),
                      exercise.sets().stream()
                          .map(set ->
                              new TemplateSet(
                                  set.weightKg(), set.reps(), set.durationSec(), set.distanceKm()))
                          .toList()))
              .toList());
    }
  }

  /** A-40 一覧 */
  @GetMapping
  public List<SummaryResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
    return templateService.list(user.id()).stream().map(SummaryResponse::from).toList();
  }

  /** A-41 1件 */
  @GetMapping("/{templateId}")
  public TemplateResponse read(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long templateId) {
    return TemplateResponse.from(templateService.find(user.id(), templateId));
  }

  /** A-42 作成 */
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public TemplateResponse create(
      @AuthenticationPrincipal AuthenticatedUser user, @RequestBody TemplateInput input) {
    return TemplateResponse.from(templateService.create(user.id(), input));
  }

  /** A-43 変更 */
  @PutMapping("/{templateId}")
  public TemplateResponse update(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable long templateId,
      @RequestBody TemplateInput input) {
    return TemplateResponse.from(templateService.update(user.id(), templateId, input));
  }

  /** A-44 削除 */
  @DeleteMapping("/{templateId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long templateId) {
    templateService.delete(user.id(), templateId);
  }
}
