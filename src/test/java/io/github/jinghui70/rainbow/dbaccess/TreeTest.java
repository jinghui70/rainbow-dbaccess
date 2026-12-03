package io.github.jinghui70.rainbow.dbaccess;

import io.github.jinghui70.rainbow.dbaccess.model.OrgNode;
import io.github.jinghui70.rainbow.dbaccess.tree.Tree;
import io.github.jinghui70.rainbow.dbaccess.tree.TreeObject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 树查询测试 — queryForTree / queryForWrapTree。
 */
class TreeTest extends BaseTest {

    @Test void testQueryForTree() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", null, "Root", "R001"),
                new OrgNode("2", "1", "Child1", "C001"),
                new OrgNode("3", "1", "Child2", "C002"),
                new OrgNode("4", "2", "Grandchild", "G001")
        });
        Tree<OrgNode> tree = dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class);
        List<OrgNode> roots = tree.getRoots();
        assertEquals(1, roots.size());
        OrgNode root = roots.get(0);
        assertEquals("1", root.getId());
        assertEquals(2, root.getChildren().size());
        assertEquals(1, root.getChildren().get(0).getChildren().size());
    }

    @Test void testSelfPidAsRoot() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", "1", "SelfRoot", "R001"),
                new OrgNode("2", "1", "Child1", "C001"),
                new OrgNode("3", "1", "Child2", "C002")
        });
        Tree<OrgNode> tree = dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class);
        List<OrgNode> roots = tree.getRoots();
        assertEquals(1, roots.size());
        OrgNode root = roots.get(0);
        assertEquals("1", root.getId());
        assertFalse(root.getChildren().contains(root), "PID 等于自身 ID 的节点不能挂为自己子节点");
        assertEquals(2, root.getChildren().size());
    }

    @Test void testSelfPidAsRootWithWrapTree() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", "1", "SelfRoot", "R001"),
                new OrgNode("2", "1", "Child1", "C001")
        });
        Tree<TreeObject<OrgNode>> tree =
                dba.select().from("T_ORG").orderBy("ID").queryForWrapTree(OrgNode.class);
        List<TreeObject<OrgNode>> roots = tree.getRoots();
        assertEquals(1, roots.size());

        TreeObject<OrgNode> root = roots.get(0);
        assertEquals("1", root.getData().getId());
        assertNull(root.getParent(), "根节点不能有父节点");
        assertFalse(root.getChildren().contains(root), "PID 等于自身 ID 的节点不能挂为自己子节点");
        assertEquals(1, root.getChildren().size());
        assertSame(root, root.getChildren().get(0).getParent());
    }

    @Test void testTwoNodeCycleThrows() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", "2", "A", "A001"),
                new OrgNode("2", "1", "B", "B001")
        });
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class));
        assertTrue(e.getMessage().contains("循环引用"), "异常信息应指明循环引用: " + e.getMessage());
    }

    @Test void testSelfCycleIsRootNotCycle() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", "1", "SelfRoot", "R001"),
                new OrgNode("2", "2", "SelfRoot2", "R002"),
                new OrgNode("3", "1", "Child", "C001")
        });
        // 自引用是根节点，两个自引用 + 一个普通根，不应被误判为环
        Tree<OrgNode> tree = dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class);
        assertEquals(2, tree.getRoots().size());
        assertEquals("1", tree.getRoots().get(0).getId());
        assertEquals("2", tree.getRoots().get(1).getId());
    }

    @Test void testCycleUnderValidRootThrows() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", null, "Root", "R001"),
                new OrgNode("2", "1", "Child1", "C001"),
                new OrgNode("3", "4", "CycleA", "A001"),
                new OrgNode("4", "3", "CycleB", "B001")
        });
        // 正常根存在时，环上的节点不会被上浮为根，必须仍然报错
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class));
        assertTrue(e.getMessage().contains("循环引用"), "异常信息应指明循环引用: " + e.getMessage());
    }

    @Test void testCycleThrowsForWrapTree() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", "2", "A", "A001"),
                new OrgNode("2", "1", "B", "B001")
        });
        assertThrows(IllegalArgumentException.class,
                () -> dba.select().from("T_ORG").queryForWrapTree(OrgNode.class));
    }

    @Test void testMissingParentIsNotCycle() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", null, "Root", "R001"),
                new OrgNode("2", "1", "Child1", "C001"),
                new OrgNode("3", "404", "Orphan", "O001")
        });
        // 父节点不在结果集中是正常的根节点上浮，不是环
        Tree<OrgNode> tree = dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class);
        assertEquals(2, tree.getRoots().size());
    }

    @Test void testNullAndSelfPidAreRoots() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", null, "NullPid", "N01"),
                new OrgNode("2", "2", "SelfPid", "S01"),
                new OrgNode("3", "1", "ChildOfNull", "C01"),
                new OrgNode("4", "2", "ChildOfSelf", "C02")
        });
        Tree<OrgNode> tree = dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class);
        List<OrgNode> roots = tree.getRoots();
        // PID 为 null 与 PID 等于自身 ID 都算根，顺序保持结果集行序
        assertEquals(2, roots.size());
        assertEquals("1", roots.get(0).getId());
        assertEquals("2", roots.get(1).getId());
        // 两者都能正常接收子节点
        assertEquals(1, roots.get(0).getChildren().size());
        assertEquals("3", roots.get(0).getChildren().get(0).getId());
        assertEquals(1, roots.get(1).getChildren().size());
        assertEquals("4", roots.get(1).getChildren().get(0).getId());
        // 自引用节点不能挂到自己名下
        assertFalse(roots.get(1).getChildren().contains(roots.get(1)));
    }

    @Test void testQueryForTreeEmpty() {
        createOrgTable();
        Tree<OrgNode> tree = dba.select().from("T_ORG").queryForTree(OrgNode.class);
        assertTrue(tree.getRoots().isEmpty());
    }

    @Test void testQueryForWrapTree() {
        createOrgTable();
        dba.insert(new OrgNode[]{
                new OrgNode("1", null, "Root", "R001"),
                new OrgNode("2", "1", "Child1", "C001"),
                new OrgNode("3", "1", "Child2", "C002"),
                new OrgNode("4", "2", "Grandchild", "G001")
        });
        Tree<TreeObject<OrgNode>> tree =
                dba.select().from("T_ORG").orderBy("ID").queryForWrapTree(OrgNode.class);
        List<TreeObject<OrgNode>> roots = tree.getRoots();
        assertEquals(1, roots.size());

        TreeObject<OrgNode> root = roots.get(0);
        assertNull(root.getParent());
        assertEquals("1", root.getData().getId());
        assertEquals("Root", root.getData().getName());

        List<TreeObject<OrgNode>> children = root.getChildren();
        assertEquals(2, children.size());
        assertEquals("2", children.get(0).getData().getId());
        assertEquals("3", children.get(1).getData().getId());
        assertSame(root, children.get(0).getParent());

        TreeObject<OrgNode> grandchild = children.get(0).getChildren().get(0);
        assertEquals("4", grandchild.getData().getId());
        assertSame(children.get(0), grandchild.getParent());
        assertNull(grandchild.getChildren());
    }

    @Test void testQueryForWrapTreeEmpty() {
        createOrgTable();
        Tree<TreeObject<OrgNode>> tree =
                dba.select().from("T_ORG").queryForWrapTree(OrgNode.class);
        assertTrue(tree.getRoots().isEmpty());
    }
}
