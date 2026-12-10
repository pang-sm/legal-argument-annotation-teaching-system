package com.nju.lawarg.annotation.application;

import com.nju.lawarg.annotation.domain.Segment;
import com.nju.lawarg.common.port.ScopeReadPort.ScopeEvidence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Compares half-open code-point intervals in the same frozen text coordinate system. */
public final class SegmentationMigrationAdvisor {
    private SegmentationMigrationAdvisor() {}

    public enum Flag { EXACT, SPLIT, MERGE, OVERLAP, UNMATCHED }

    public record Candidate(UUID newSegmentId, int newStartCp, int newEndCp, int overlapCp,
                            BigDecimal oldCoverage, BigDecimal newCoverage, BigDecimal iou, List<Flag> flags) {}
    public record Entry(UUID oldSegmentId, int oldStartCp, int oldEndCp, List<UUID> candidateNewSegmentIds,
                        List<Flag> flags, List<Candidate> candidates) {}
    public record Advice(UUID oldSegVersionId, UUID newSegVersionId, String oldTextHash, String newTextHash,
                         boolean requiresAlignment, String code, List<Entry> entries,
                         List<UUID> unmatchedNewSegmentIds) {}

    private record Intersection(Segment target, int length) {}

    public static boolean sameCoordinates(ScopeEvidence oldBasis, ScopeEvidence newBasis) {
        return oldBasis.revisionId().equals(newBasis.revisionId()) && oldBasis.textHash().equals(newBasis.textHash())
                && oldBasis.scope().scopeHash().equals(newBasis.scope().scopeHash())
                && oldBasis.scope().startCp() == newBasis.scope().startCp()
                && oldBasis.scope().endCp() == newBasis.scope().endCp();
    }

    public static Advice compare(UUID oldId, UUID newId, ScopeEvidence oldBasis, ScopeEvidence newBasis,
                                 List<Segment> oldSegments, List<Segment> newSegments) {
        if (!sameCoordinates(oldBasis, newBasis)) {
            return new Advice(oldId, newId, oldBasis.textHash(), newBasis.textHash(), true,
                    "NEEDS_ALIGNMENT", List.of(), List.of());
        }
        List<Segment> left = oldSegments.stream().sorted(Comparator.comparingInt(Segment::startCp)).toList();
        List<Segment> right = newSegments.stream().sorted(Comparator.comparingInt(Segment::startCp)).toList();
        Map<UUID, List<Intersection>> oldLinks = new HashMap<>();
        Map<UUID, Integer> newDegree = new HashMap<>();

        int i = 0;
        int j = 0;
        while (i < left.size() && j < right.size()) {
            Segment old = left.get(i);
            Segment next = right.get(j);
            int length = Math.min(old.endCp(), next.endCp()) - Math.max(old.startCp(), next.startCp());
            if (length > 0) {
                oldLinks.computeIfAbsent(old.id(), ignored -> new ArrayList<>()).add(new Intersection(next, length));
                newDegree.merge(next.id(), 1, Integer::sum);
            }
            if (old.endCp() <= next.endCp()) {
                i++;
            }
            if (next.endCp() <= old.endCp()) {
                j++;
            }
        }

        List<Entry> entries = new ArrayList<>();
        for (Segment old : left) {
            List<Intersection> neighbors = oldLinks.getOrDefault(old.id(), List.of());
            List<Candidate> candidates = neighbors.stream()
                    .map(link -> candidate(old, link, neighbors.size(), newDegree.get(link.target().id()))).toList();
            EnumSet<Flag> flags = EnumSet.noneOf(Flag.class);
            if (candidates.isEmpty()) {
                flags.add(Flag.UNMATCHED);
            } else {
                candidates.forEach(match -> flags.addAll(match.flags()));
            }
            entries.add(new Entry(old.id(), old.startCp(), old.endCp(),
                    candidates.stream().map(Candidate::newSegmentId).toList(), List.copyOf(flags), candidates));
        }
        List<UUID> unmatchedNew = right.stream().map(Segment::id).filter(id -> !newDegree.containsKey(id)).toList();
        return new Advice(oldId, newId, oldBasis.textHash(), newBasis.textHash(), false, "OK", entries, unmatchedNew);
    }

    private static Candidate candidate(Segment old, Intersection link, int oldDegree, int newDegree) {
        Segment next = link.target();
        EnumSet<Flag> flags = EnumSet.noneOf(Flag.class);
        if (old.startCp() == next.startCp() && old.endCp() == next.endCp()) {
            flags.add(Flag.EXACT);
        } else {
            if (oldDegree > 1) {
                flags.add(Flag.SPLIT);
            }
            if (newDegree > 1) {
                flags.add(Flag.MERGE);
            }
            if (flags.isEmpty()) {
                flags.add(Flag.OVERLAP);
            }
        }
        int length = link.length();
        return new Candidate(next.id(), next.startCp(), next.endCp(), length,
                ratio(length, old.endCp() - old.startCp()), ratio(length, next.endCp() - next.startCp()),
                ratio(length, Math.max(old.endCp(), next.endCp()) - Math.min(old.startCp(), next.startCp())),
                List.copyOf(flags));
    }

    private static BigDecimal ratio(int numerator, int denominator) {
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 12, RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }
}
