package com.nju.lawarg.teaching;

import com.nju.lawarg.teaching.application.AnswerComparator;
import com.nju.lawarg.teaching.domain.TeachingAttemptPayload;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerComparatorTest {

    private final AnswerComparator comparator = new AnswerComparator();

    @Test
    void unsupportedDimensionsDoNotProduceOrReduceAScore() {
        var result = comparator.compare(attempt(List.of(), List.of(), List.of()), List.of(
                new AnswerComparator.AnswerItemSpec("boundary", "S1", "BOUNDARY", "{}", "§2.3", true)));
        assertThat(result.comparable()).isZero();
        assertThat(result.hasScore()).isFalse();
        assertThat(result.items()).isEmpty();
    }

    @Test
    void itemsWithoutConfiguredExpectedValuesDoNotEnterTheDenominator() {
        var result = comparator.compare(attempt(List.of(), List.of(), List.of()), List.of(
                new AnswerComparator.AnswerItemSpec("label", "S1", "ELEMENT_LABEL", "{}", "", true),
                new AnswerComparator.AnswerItemSpec("key", "R1", "RELATION_KEY", "null", "", true),
                new AnswerComparator.AnswerItemSpec("members", "R2", "RELATION_MEMBER",
                        "{\"kind\":\"J\",\"members\":\"\"}", "", true)));
        assertThat(result.items()).isEmpty();
        assertThat(result.hasScore()).isFalse();
    }

    @Test
    void membershipCannotBeAssembledFromSeparateRelations() {
        var payload = attempt(List.of(), List.of(
                new TeachingAttemptPayload.RelationAnswer("j1", "J", List.of(
                        new TeachingAttemptPayload.Arg("S1", null), new TeachingAttemptPayload.Arg("S2", null))),
                new TeachingAttemptPayload.RelationAnswer("j2", "J", List.of(
                        new TeachingAttemptPayload.Arg("S3", null), new TeachingAttemptPayload.Arg("S4", null)))),
                List.of("j1", "j2"));
        var result = comparator.compare(payload, List.of(new AnswerComparator.AnswerItemSpec(
                "members", "r", "RELATION_MEMBER", "{\"kind\":\"J\",\"members\":\"P:S1,P:S3\"}", "§5.1.2", true)));
        assertThat(result.correct()).isZero();
    }

    private static TeachingAttemptPayload attempt(List<TeachingAttemptPayload.ElementAnswer> elements,
                                                  List<TeachingAttemptPayload.RelationAnswer> relations,
                                                  List<String> roots) {
        return new TeachingAttemptPayload("1.0", elements, relations, roots);
    }

    @Test
    void comparesEnabledElementItemsOnly() {
        var payload = attempt(List.of(
                new TeachingAttemptPayload.ElementAnswer("S1", "SF", null),
                new TeachingAttemptPayload.ElementAnswer("S2", "GM-L", null)),
                List.of(), List.of());
        var outcome = comparator.compare(payload, List.of(
                new AnswerComparator.AnswerItemSpec("i1", "S1", "ELEMENT_LABEL",
                        "{\"labelCode\":\"SF\"}", "§4.2", true),
                new AnswerComparator.AnswerItemSpec("i2", "S2", "ELEMENT_LABEL",
                        "{\"labelCode\":\"SM\"}", "§4.2", true),
                new AnswerComparator.AnswerItemSpec("i3", "S2", "ELEMENT_LABEL",
                        "{\"labelCode\":\"GM-L\"}", "§4.2", false)));
        assertThat(outcome.comparable()).isEqualTo(2);
        assertThat(outcome.correct()).isEqualTo(1);
        assertThat(outcome.items()).extracting(AnswerComparator.ItemOutcome::correct)
                .containsExactly(true, false);
    }

    @Test
    void comparesRelationCanonicalKeysAndDirection() {
        String relId = java.util.UUID.randomUUID().toString();
        var payload = attempt(List.of(
                new TeachingAttemptPayload.ElementAnswer("S1", "SF", null),
                new TeachingAttemptPayload.ElementAnswer("S2", "SM", null)),
                List.of(new TeachingAttemptPayload.RelationAnswer(relId, "S",
                        List.of(new TeachingAttemptPayload.Arg("S1", null),
                                new TeachingAttemptPayload.Arg("S2", null)))),
                List.of(relId));
        var outcome = comparator.compare(payload, List.of(
                new AnswerComparator.AnswerItemSpec("i1", "rel", "RELATION_KEY",
                        "{\"canonicalKey\":\"S(P:S1,P:S2)\"}", "§5.1.1", true),
                new AnswerComparator.AnswerItemSpec("i2", "rel", "RELATION_KEY",
                        "{\"canonicalKey\":\"S(P:S2,P:S1)\"}", "§5.1.1", true)));
        assertThat(outcome.correct()).isEqualTo(1);
        assertThat(outcome.items().get(0).correct()).isTrue();
        assertThat(outcome.items().get(1).correct()).isFalse();
        assertThat(outcome.items().get(1).actual()).isEqualTo("S(P:S1,P:S2)");
    }

    @Test
    void sameSupportReceivesItemFeedbackAccordingToTheConfiguredDirection() {
        String relationId = "support";
        var payload = attempt(List.of(), List.of(new TeachingAttemptPayload.RelationAnswer(relationId, "S",
                List.of(new TeachingAttemptPayload.Arg("S1", null), new TeachingAttemptPayload.Arg("S2", null)))),
                List.of(relationId));
        var matching = comparator.compare(payload, List.of(new AnswerComparator.AnswerItemSpec(
                "question", relationId, "RELATION_DIRECTION", "{\"canonicalKey\":\"S(P:S1,P:S2)\"}", "§5.1.1", true)));
        var reversed = comparator.compare(payload, List.of(new AnswerComparator.AnswerItemSpec(
                "question", relationId, "RELATION_DIRECTION", "{\"canonicalKey\":\"S(P:S2,P:S1)\"}", "§5.1.1", true)));

        assertThat(matching.comparable()).isEqualTo(1);
        assertThat(reversed.comparable()).isEqualTo(1);
        assertThat(matching.items()).containsExactly(new AnswerComparator.ItemOutcome("question", relationId,
                "RELATION_DIRECTION", "S(P:S1,P:S2)", "S(P:S1,P:S2)", true, "关系结构一致", "§5.1.1", "ANSWERED"));
        assertThat(reversed.items()).containsExactly(new AnswerComparator.ItemOutcome("question", relationId,
                "RELATION_DIRECTION", "S(P:S2,P:S1)", "S(P:S1,P:S2)", false, "关系类型或方向不同", "§5.1.1", "ANSWERED"));
    }

    @Test
    void noConfiguredItemsProducesNoScore() {
        var outcome = comparator.compare(attempt(List.of(), List.of(), List.of()), List.of());
        assertThat(outcome.hasScore()).isFalse();
        assertThat(outcome.comparable()).isZero();
    }

    @Test
    void jointMembershipIsOrderInsensitive() {
        String relId = java.util.UUID.randomUUID().toString();
        var payload = attempt(List.of(
                new TeachingAttemptPayload.ElementAnswer("S2", "SF", null),
                new TeachingAttemptPayload.ElementAnswer("S1", "SM", null)),
                List.of(new TeachingAttemptPayload.RelationAnswer(relId, "J",
                        List.of(new TeachingAttemptPayload.Arg("S2", null),
                                new TeachingAttemptPayload.Arg("S1", null)))),
                List.of(relId));
        var outcome = comparator.compare(payload, List.of(
                new AnswerComparator.AnswerItemSpec("i1", "rel", "RELATION_KEY",
                        "{\"canonicalKey\":\"J(P:S1,P:S2)\"}", "§5.1.2", true)));
        assertThat(outcome.correct()).isEqualTo(1);
    }

    @Test
    void omittedRelationDoesNotLeakUnrelatedStudentRelationsAndMislabeledShowsOnlyTargetPair() {
        var payload = attempt(List.of(), List.of(
                new TeachingAttemptPayload.RelationAnswer("r-unrelated", "J",
                        List.of(new TeachingAttemptPayload.Arg("S2", null),
                                new TeachingAttemptPayload.Arg("S4", null))),
                new TeachingAttemptPayload.RelationAnswer("r-wrong-kind", "A",
                        List.of(new TeachingAttemptPayload.Arg("S3", null),
                                new TeachingAttemptPayload.Arg("S5", null)))),
                List.of("r-unrelated", "r-wrong-kind"));
        var outcome = comparator.compare(payload, List.of(
                new AnswerComparator.AnswerItemSpec("omitted-key", "S(P:S1,P:S3)", "RELATION_KEY",
                        "{\"canonicalKey\":\"S(P:S1,P:S3)\"}", "§5.1.1", true),
                new AnswerComparator.AnswerItemSpec("mislabeled-key", "S(P:S3,P:S5)", "RELATION_KEY",
                        "{\"canonicalKey\":\"S(P:S3,P:S5)\"}", "§5.1.1", true),
                new AnswerComparator.AnswerItemSpec("omitted-member", "J(P:S1,P:S5)", "RELATION_MEMBER",
                        "{\"kind\":\"J\",\"members\":\"P:S1,P:S5\"}", "§5.1.2", true)));

        assertThat(outcome.comparable()).isEqualTo(3);
        assertThat(outcome.correct()).isZero();
        var omittedKey = outcome.items().get(0);
        assertThat(omittedKey.answerStatus()).isEqualTo("NOT_ANSWERED");
        assertThat(omittedKey.actual()).isEqualTo("（未建立该关系）");

        var mislabeledKey = outcome.items().get(1);
        assertThat(mislabeledKey.answerStatus()).isEqualTo("ANSWERED");
        assertThat(mislabeledKey.actual()).isEqualTo("A(P:S3,P:S5)");

        var omittedMember = outcome.items().get(2);
        assertThat(omittedMember.answerStatus()).isEqualTo("NOT_ANSWERED");
        assertThat(omittedMember.actual()).isEqualTo("（未建立该关系）");
    }
}
