package com.example.aiwrongquestionatlasbook;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class KnowledgeHierarchyTest {
    private final KnowledgePoint parent = point(1, "三角函数", 0);
    private final KnowledgePoint sine = point(2, "正弦", 1);
    private final KnowledgePoint cosine = point(3, "余弦", 1);

    private static KnowledgePoint point(long id, String name, long parentId) {
        return new KnowledgePoint(id, name, "数学", parentId, "", 0, 0, 0, 0, 0);
    }

    private List<KnowledgeHierarchy.Row> search(String keyword) {
        return KnowledgeHierarchy.build(Arrays.asList(sine, parent, cosine), keyword,
                WrongQuestionDatabase.SORT_NAME, false, ids -> {
                    assertEquals(Arrays.asList(1L, 2L, 3L), ids);
                    return KnowledgeHierarchy.KpStats.fromAggregate(2, 1, 150);
                });
    }

    @Test
    public void parentMatchShowsAllChildrenEvenWhenChildComesFirst() {
        List<KnowledgeHierarchy.Row> rows = search("三角");
        assertEquals(3, rows.size());
        assertEquals(parent, rows.get(0).parent);
        assertEquals(sine, rows.get(1).point);
        assertEquals(cosine, rows.get(2).point);
    }

    @Test
    public void childMatchKeepsWholeGroupStatistics() {
        List<KnowledgeHierarchy.Row> rows = search("余弦");
        assertEquals(2, rows.size());
        assertEquals(Collections.singletonList(cosine), rows.get(0).children);
        assertEquals(75, rows.get(0).stats.progressPercent);
        assertEquals(cosine, rows.get(1).point);
    }

    @Test
    public void missingParentLeavesStandaloneCardWithoutGroupHeader() {
        List<KnowledgeHierarchy.Row> rows = KnowledgeHierarchy.build(
                Collections.singletonList(sine), "", WrongQuestionDatabase.SORT_NAME,
                false, ids -> { throw new AssertionError("独立卡片无需分组统计"); });
        assertEquals(1, rows.size());
        assertEquals(KnowledgeHierarchy.TYPE_ITEM, rows.get(0).type);
        assertNull(rows.get(0).parent);
        assertEquals(sine, rows.get(0).point);
    }
}
