package com.nju.lawarg.argument;

import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.ArgumentPayload.ArgInput;
import com.nju.lawarg.argument.domain.ArgumentPayload.RelationNodeInput;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.LabelDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RelationIdentityTest {
    private final RelationValidator validator = new RelationValidator(500, 30);
    private final GuideRuleSet guide = new GuideRuleSet(null, List.of(), List.of(
            new LabelDefinition(UUID.randomUUID(), UUID.randomUUID(), "SF", "SF", true, "proposition", "事实")));
    private final ArgInput first = new ArgInput(UUID.randomUUID().toString(), null);
    private final ArgInput second = new ArgInput(UUID.randomUUID().toString(), null);

    private ValidationResult validate(List<RelationNodeInput> nodes, String root) {
        var payload = new ArgumentPayload("1.0", List.of(), nodes, List.of(root));
        return validator.validate(payload, guide, Map.of(first.segmentId(), "SF", second.segmentId(), "SF"), true);
    }

    @Test
    void twoSpellingsOfOneSnapshotUuidCannotIdentifyDifferentNodes() {
        String id = "abcd1234-0000-4000-8000-000000000000";
        var support = new RelationNodeInput(id, "S", List.of(first, second));
        var attack = new RelationNodeInput(id.toUpperCase(Locale.ROOT), "A", List.of(first, second));
        assertThat(validate(List.of(support, attack), id).errors())
                .extracting(ValidationResult.Issue::code).contains("DUPLICATE_NODE_ID");
        assertThat(validate(List.of(attack), attack.id()).ok()).isTrue();
    }

    @Test
    void shortenedUuidIsInvalidEvenWhenJavaCanParseIt() {
        var node = new RelationNodeInput("1-2-3-4-5", "S", List.of(first, second));
        assertThat(validate(List.of(node), node.id()).errors())
                .extracting(ValidationResult.Issue::code).contains("INVALID_NODE_ID");
    }

    @Test
    void equivalentChildExpressionsCannotCountAsTwoJointMembers() {
        var left = new RelationNodeInput(UUID.randomUUID().toString(), "M", List.of(first, second));
        var right = new RelationNodeInput(UUID.randomUUID().toString(), "M", List.of(first, second));
        var joint = new RelationNodeInput(UUID.randomUUID().toString(), "J",
                List.of(new ArgInput(null, left.id()), new ArgInput(null, right.id())));
        assertThat(validate(List.of(left, right, joint), joint.id()).errors())
                .extracting(ValidationResult.Issue::code).contains("DUPLICATE_ARG");
    }

    @Test
    void reversedMatchesRemainDifferentJointMembers() {
        var left = new RelationNodeInput(UUID.randomUUID().toString(), "M", List.of(first, second));
        var right = new RelationNodeInput(UUID.randomUUID().toString(), "M", List.of(second, first));
        var joint = new RelationNodeInput(UUID.randomUUID().toString(), "J",
                List.of(new ArgInput(null, left.id()), new ArgInput(null, right.id())));
        assertThat(validate(List.of(left, right, joint), joint.id()).errors()).isEmpty();
    }
}
