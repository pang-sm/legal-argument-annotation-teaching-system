package com.nju.lawarg.argument;

import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RelationValidatorTest {
    @Test
    void sharedDagCannotExpandPastTheExpressionResourceBudget() {
        String p1 = id(), p2 = id();
        var nodes = new java.util.ArrayList<ArgumentPayload.RelationNodeInput>();
        nodes.add(new ArgumentPayload.RelationNodeInput(id(), "S", List.of(seg(p1), seg(p2))));
        nodes.add(new ArgumentPayload.RelationNodeInput(id(), "A", List.of(seg(p1), seg(p2))));
        for (int i = 2; i < 24; i++) {
            nodes.add(new ArgumentPayload.RelationNodeInput(id(), "S",
                    List.of(rel(nodes.get(i-1).id()), rel(nodes.get(i-2).id()))));
        }
        var result = validate(new ArgumentPayload("1.0", List.of(), nodes,
                List.of(nodes.get(nodes.size()-1).id())), Map.of(p1,"SF",p2,"SM"));
        assertThat(result.errors()).extracting(ValidationResult.Issue::code).contains("RELATION_TOO_LARGE");
    }
    @Test
    void rejectsTwoEquivalentEffectiveRelations() {
        String p1 = id(), p2 = id(), first = id(), duplicate = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(first, "S", List.of(seg(p1), seg(p2))),
                new ArgumentPayload.RelationNodeInput(duplicate, "S", List.of(seg(p1), seg(p2)))), List.of(first, duplicate));
        assertThat(validate(payload, Map.of(p1, "SF", p2, "SM")).errors())
                .extracting(ValidationResult.Issue::code).contains("DUPLICATE_CANONICAL");
    }

    @Test
    void matchingWarnsWhenACombinationContainsGeneralJudgments() {
        String general = id(), individual = id(), target = id(), joint = id(), match = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(joint, "J", List.of(seg(general), seg(individual))),
                new ArgumentPayload.RelationNodeInput(match, "M", List.of(rel(joint), seg(target)))), List.of(match));
        var result = validate(payload, Map.of(general, "GF", individual, "SF", target, "GM-L"));
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).extracting(ValidationResult.Issue::code).contains("MATCH_SOURCE_NOT_INDIVIDUAL");
    }

    @Test
    void malformedMatchArgumentsKeepStructuralDiagnostics() {
        String joint = id(), match = id();
        var missingChild = new ArgumentPayload.RelationNodeInput(match, "M",
                java.util.Arrays.asList(rel(id()), null));
        var emptyJoint = new ArgumentPayload.RelationNodeInput(joint, "J", null);
        var invalidJoint = new ArgumentPayload.RelationNodeInput(id(), "M",
                java.util.Arrays.asList(rel(joint), null));
        var payload = new ArgumentPayload("1.0", List.of(), List.of(missingChild, emptyJoint, invalidJoint),
                List.of(match, invalidJoint.id()));
        assertThat(validate(payload, Map.of()).errors()).extracting(ValidationResult.Issue::code)
                .contains("EMPTY_ARG", "UNKNOWN_RELATION_REF", "INVALID_ARG_COUNT");
    }

    private final RelationValidator validator = new RelationValidator(500, 30);
    private final GuideRuleSet guide = guide();

    private static GuideRuleSet guide() {
        UUID versionId = UUID.randomUUID();
        GuideVersion version = new GuideVersion(versionId, "v1.2-test", null, "hash", "ACTIVE",
                null, Instant.now(), Instant.now());
        List<GuideEntry> entries = List.of(new GuideEntry(UUID.randomUUID(), versionId, "relations",
                "关系", "S/A/J/M/I", null, 0));
        List<LabelDefinition> labels = List.of(
                label(versionId, "SF", "SF", true),
                label(versionId, "GF", "GF", true),
                label(versionId, "SM", "SM", true),
                label(versionId, "SM-C", "SM", true),
                label(versionId, "GM-L", "GM", true),
                label(versionId, "GM-I", "GM", true),
                label(versionId, "IS", "IS", false));
        return new GuideRuleSet(version, entries, labels);
    }

    private static LabelDefinition label(UUID versionId, String code, String base, boolean prop) {
        return new LabelDefinition(UUID.randomUUID(), versionId, code, base, prop, "relations", code);
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static ArgumentPayload.ArgInput seg(String id) {
        return new ArgumentPayload.ArgInput(id, null);
    }

    private static ArgumentPayload.ArgInput rel(String id) {
        return new ArgumentPayload.ArgInput(null, id);
    }

    private ValidationResult validate(ArgumentPayload payload, Map<String, String> labels) {
        return validator.validate(payload, guide, labels, true, true);
    }

    @Test
    void nullNodeProducesValidationErrorRatherThanServerFailure() {
        var payload = new ArgumentPayload("1.0", List.of(), java.util.Arrays.asList((ArgumentPayload.RelationNodeInput) null), List.of());
        assertThat(validate(payload, Map.of()).errors()).extracting(ValidationResult.Issue::code)
                .contains("MISSING_NODE_ID");
    }

    @Test
    void acceptsSimpleSupportWithDirection() {
        String p1 = id();
        String p2 = id();
        String node = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(node, "S", List.of(seg(p1), seg(p2)))), List.of(node));
        var result = validate(payload, Map.of(p1, "SF", p2, "SM"));
        assertThat(result.ok()).isTrue();
        assertThat(result.normalized().canonicalByNode().get(node)).isEqualTo("S(P:" + p1 + ",P:" + p2 + ")");
    }

    @Test
    void rejectsWrongArgumentCount() {
        String p1 = id();
        String node = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(node, "S", List.of(seg(p1)))), List.of(node));
        var result = validate(payload, Map.of(p1, "SF"));
        assertThat(result.ok()).isFalse();
        assertThat(result.errors()).extracting(ValidationResult.Issue::code)
                .contains("INVALID_ARG_COUNT");
    }

    @Test
    void rejectsNonPropositionInRelation() {
        String p1 = id();
        String p2 = id();
        String node = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(node, "S", List.of(seg(p1), seg(p2)))), List.of(node));
        var result = validate(payload, Map.of(p1, "IS", p2, "SM"));
        assertThat(result.errors()).extracting(ValidationResult.Issue::code)
                .contains("NON_PROPOSITION_IN_RELATION");
    }

    @Test
    void rejectsReferenceCycleButAllowsSharedSubstructure() {
        String p1 = id();
        String p2 = id();
        String r1 = id();
        String r2 = id();
        var cyclic = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(r1, "S", List.of(seg(p1), rel(r2))),
                new ArgumentPayload.RelationNodeInput(r2, "A", List.of(seg(p2), rel(r1)))), List.of(r1));
        assertThat(validate(cyclic, Map.of(p1, "SF", p2, "SF")).errors())
                .extracting(ValidationResult.Issue::code).contains("RELATION_REFERENCE_CYCLE");

        String shared = id();
        String top = id();
        var valid = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(shared, "S", List.of(seg(p1), seg(p2))),
                new ArgumentPayload.RelationNodeInput(top, "A", List.of(seg(p1), rel(shared)))),
                List.of(shared, top));
        var ok = validate(valid, Map.of(p1, "SF", p2, "SM"));
        assertThat(ok.ok()).isTrue();
    }

    @Test
    void rejectsSelfReference() {
        String p1 = id();
        String node = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(node, "S", List.of(seg(p1), rel(node)))), List.of(node));
        assertThat(validate(payload, Map.of(p1, "SF")).errors())
                .extracting(ValidationResult.Issue::code).contains("RELATION_SELF_REFERENCE");
    }

    @Test
    void rejectsDuplicateMembersInJoint() {
        String p1 = id();
        String node = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(node, "J", List.of(seg(p1), seg(p1)))), List.of(node));
        assertThat(validate(payload, Map.of(p1, "SF")).errors())
                .extracting(ValidationResult.Issue::code).contains("DUPLICATE_ARG");
    }

    @Test
    void jointCanonicalKeyIsOrderInsensitiveWhileAttackIsOrdered() {
        String p1 = id();
        String p2 = id();
        String j1 = id();
        String j2 = id();
        var joint = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(j1, "J", List.of(seg(p1), seg(p2)))), List.of(j1));
        var reversedJoint = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(j2, "J", List.of(seg(p2), seg(p1)))), List.of(j2));
        var jointResult = validate(joint, Map.of(p1, "SF", p2, "SM"));
        var reversedJointResult = validate(reversedJoint, Map.of(p1, "SF", p2, "SM"));
        assertThat(jointResult.ok()).isTrue();
        assertThat(reversedJointResult.ok()).isTrue();
        assertThat(jointResult.normalized().canonicalByNode().get(j1))
                .isEqualTo(reversedJointResult.normalized().canonicalByNode().get(j2));

        String a1 = id();
        String a2 = id();
        var attack = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(a1, "A", List.of(seg(p1), seg(p2))),
                new ArgumentPayload.RelationNodeInput(a2, "A", List.of(seg(p2), seg(p1)))),
                List.of(a1, a2));
        var attackResult = validate(attack, Map.of(p1, "SF", p2, "SF"));
        assertThat(attackResult.ok()).isTrue();
        assertThat(attackResult.normalized().canonicalByNode().get(a1))
                .isNotEqualTo(attackResult.normalized().canonicalByNode().get(a2));
    }

    @Test
    void acceptsNestedAttackOnSupportAndReportsUnusualSupportAsWarning() {
        String p1 = id();
        String p2 = id();
        String p3 = id();
        String s = id();
        String a = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(s, "S", List.of(seg(p1), seg(p2))),
                new ArgumentPayload.RelationNodeInput(a, "A", List.of(seg(p3), rel(s)))),
                List.of(s, a));
        var result = validate(payload, Map.of(p1, "SF", p2, "SM", p3, "SF"));
        assertThat(result.ok()).isTrue();
        assertThat(result.normalized().canonicalByNode().get(a)).startsWith("A(P:" + p3 + ",S(");

        String unusual = id();
        var warning = validate(new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(unusual, "S", List.of(seg(p1), seg(p2)))), List.of(unusual)),
                Map.of(p1, "SM", p2, "GM-L"));
        assertThat(warning.ok()).isTrue();
        assertThat(warning.warnings()).extracting(ValidationResult.Issue::code)
                .contains("UNUSUAL_SUPPORT_DIRECTION");
    }

    @Test
    void rejectsUnknownReferenceAndNonUuidNode() {
        String p1 = id();
        var unknown = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(id(), "S", List.of(seg(p1), seg(id())))),
                List.of());
        assertThat(validate(unknown, Map.of(p1, "SF")).errors())
                .extracting(ValidationResult.Issue::code).contains("UNKNOWN_SEGMENT");

        var badId = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput("r1", "S", List.of(seg(p1), seg(p1)))), List.of("r1"));
        assertThat(validate(badId, Map.of(p1, "SF")).errors())
                .extracting(ValidationResult.Issue::code).contains("INVALID_NODE_ID");
    }

    @Test
    void enforcesDepthLimit() {
        RelationValidator shallow = new RelationValidator(500, 2);
        String p1 = id();
        String p2 = id();
        String leaf = id();
        String mid = id();
        String top = id();
        var payload = new ArgumentPayload("1.0", List.of(), List.of(
                new ArgumentPayload.RelationNodeInput(leaf, "S", List.of(seg(p1), seg(p2))),
                new ArgumentPayload.RelationNodeInput(mid, "S", List.of(rel(leaf), seg(p2))),
                new ArgumentPayload.RelationNodeInput(top, "S", List.of(rel(mid), seg(p1)))),
                List.of(top));
        var result = shallow.validate(payload, guide, Map.of(p1, "SF", p2, "SM"), true, true);
        assertThat(result.errors()).extracting(ValidationResult.Issue::code)
                .contains("RELATION_DEPTH_EXCEEDED");
    }
}
