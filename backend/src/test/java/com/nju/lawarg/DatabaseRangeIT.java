package com.nju.lawarg;

import com.nju.lawarg.common.Hashes;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class DatabaseRangeIT extends SupportFlows {
    @Test
    void directSqlCannotInsertOverlapsButAdjacentRangesAndOtherVersionsAreAllowed() {
        World world = worldWithText("range-db", "甲😀𠀀乙丙丁");
        UUID task = UUID.fromString(createFormalTask(world, "区间数据库保护").get("id").toString());
        UUID first = segmentation(task, world), second = segmentation(task, world);
        insert(first, 1, 0, 3, "甲😀𠀀");
        assertThatThrownBy(() -> insert(first, 2, 2, 5, "𠀀乙丙"))
                .isInstanceOf(DataIntegrityViolationException.class);
        insert(first, 2, 3, 6, "乙丙丁");
        insert(second, 1, 0, 6, "甲😀𠀀乙丙丁");
        assertThat(jdbc.queryForObject("select count(*) from segment where seg_version_id in (?,?)", Integer.class, first, second)).isEqualTo(3);
        assertThatThrownBy(() -> insert(second, 2, 6, 8, "越界"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    private UUID segmentation(UUID task, World world) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into segmentation_version(id,task_id,scope_id,kind,state,confirmed_by,content_hash) values(?,?,?,'UNIFIED','CONFIRMED',?,?)",
                id, task, world.scopeId(), world.adjudicatorId(), Hashes.sha256("range"));
        return id;
    }
    private void insert(UUID version, int ordinal, int start, int end, String quote) {
        jdbc.update("insert into segment(id,seg_version_id,ordinal,start_cp,end_cp,quote_text) values(?,?,?,?,?,?)",
                UUID.randomUUID(), version, ordinal, start, end, quote);
    }
}
