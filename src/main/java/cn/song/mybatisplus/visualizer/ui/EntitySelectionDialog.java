package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.psi.EntityClassFinder;
import cn.song.mybatisplus.visualizer.reverse.SqlToJavaConverter;
import com.intellij.openapi.application.ApplicationManager;
import cn.song.mybatisplus.visualizer.util.IconScaler;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.icons.AllIcons;
import com.intellij.ide.util.gotoByName.ChooseByNamePopup;
import com.intellij.ide.util.gotoByName.ChooseByNamePopupComponent;
import com.intellij.ide.util.gotoByName.GotoClassModel2;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.BoxLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 实体类选择弹窗（SQL→Java 反向转换手动指定实体）。
 *
 * 自动推断未命中或多表 JOIN 时，按 SQL 涉及的表逐行列出，每行可从项目实体中指定一个实体。
 */
public class EntitySelectionDialog extends DialogWrapper {

    /** 选中确认回调。 */
    public interface ConfirmCallback {
        void confirm(Map<String, PsiClass> result);
    }

    /** 一行 = SQL 涉及的一张表（主表或 JOIN 副表）。 */
    public static final class TableRow {
        public final String key;
        public final String label;
        public final List<PsiClass> candidates;
        /** SQL 表名；null 表示纯展示行，不参与依赖库扫描后的重解析。 */
        @Nullable public final String tableName;

        public TableRow(String key, String label, List<PsiClass> candidates) {
            this(key, label, candidates, null);
        }

        public TableRow(String key, String label, List<PsiClass> candidates, @Nullable String tableName) {
            this.key = key;
            this.label = label;
            this.candidates = candidates;
            this.tableName = tableName;
        }

        @Nullable public String getTableName() { return tableName; }
        public TableRow withCandidates(List<PsiClass> value) { return new TableRow(key, label, value, tableName); }

        public String getKey() { return key; }
        public String getLabel() { return label; }
        public List<PsiClass> getCandidates() { return candidates; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TableRow)) return false;
            TableRow that = (TableRow) o;
            return key.equals(that.key) && label.equals(that.label) && candidates.equals(that.candidates)
                && java.util.Objects.equals(tableName, that.tableName);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(key, label, candidates, tableName);
        }

        @Override
        public String toString() {
            return "TableRow{key='" + key + "', label='" + label + "', candidates=" + candidates + ", tableName=" + tableName + '}';
        }
    }

    private final ConfirmCallback onConfirm;
    private final List<TableRow> currentRows;
    private JPanel rowsPanel;
    private JButton scanButton;
    private final Map<String, PsiClass> selections = new HashMap<>();
    private final Map<String, JBLabel> selectionLabels = new HashMap<>();
    private final Project project;

    public EntitySelectionDialog(@NotNull Project project, @NotNull List<TableRow> rows, @NotNull ConfirmCallback onConfirm) {
        super(project, true);
        this.project = project;
        this.currentRows = new java.util.ArrayList<>(rows);
        this.onConfirm = onConfirm;
        setTitle(MpSqlVisualizerBundle.message("dialog.selectEntity.title"));
        // 插件语言独立于 IDE 语言：显式覆盖默认 OK/Cancel 文案（见 MultiValuePasteDialog 同款说明）。
        setOKButtonText(MpSqlVisualizerBundle.message("dialog.ok"));
        setCancelButtonText(MpSqlVisualizerBundle.message("dialog.preview.cancel"));
        init();
    }

    @Override
    protected JComponent createCenterPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        rowsPanel = panel;
        for (TableRow row : currentRows) {
            panel.add(buildRow(row));
            selections.put(row.key, row.candidates.isEmpty() ? null : row.candidates.get(0));
        }
        // T-EntityDialogPreselectLabel：预选写入发生在 buildRow 之后，而 buildRow 内部的
        // refreshRow 读的是 selections——那时还是 null，标签会渲染成「未指定」且此后无任何刷新。
        // 这里统一再刷一遍（不依赖 buildRow 与赋值的先后顺序，将来 buildRow 里再加读 selections
        // 的逻辑也不会重踩）。
        for (TableRow row : currentRows) {
            JBLabel label = selectionLabels.get(row.key);
            if (label != null) refreshRow(row, label);
        }
        int height = Math.min(currentRows.size() * ROW_HEIGHT + DIALOG_PADDING, DIALOG_MAX_HEIGHT);
        JScrollPane scroll = new JScrollPane(panel);
        scroll.setPreferredSize(new Dimension(DIALOG_WIDTH, height));
        JPanel content = new JPanel(new java.awt.BorderLayout());
        content.add(scroll, java.awt.BorderLayout.CENTER);
        content.add(buildScanBar(), java.awt.BorderLayout.SOUTH);
        return content;
    }

    /** 后台开关关闭或希望立刻获取结果时，可显式触发同一趟依赖库扫描。 */
    private JComponent buildScanBar() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        panel.setOpaque(false);
        JButton button = new JButton(MpSqlVisualizerBundle.message("dialog.selectEntity.scanLibraries"));
        button.setToolTipText(MpSqlVisualizerBundle.message("dialog.selectEntity.scanLibraries.tip"));
        button.addActionListener(e -> scanLibrariesAndRefresh());
        scanButton = button;
        panel.add(button);
        return panel;
    }

    /** BGT 分片扫描 → EDT 重建 UI；扫描期间禁用按钮防重复投递。 */
    private void scanLibrariesAndRefresh() {
        if (currentRows.stream().noneMatch(row -> row.tableName != null)) return;
        if (scanButton != null) scanButton.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            List<TableRow> result;
            try {
                result = refreshCandidatesFromLibraries();
            } catch (Throwable ignored) {
                result = null;
            }
            final List<TableRow> refreshed = result;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (scanButton != null) scanButton.setEnabled(true);
                if (refreshed != null) {
                    currentRows.clear();
                        // T4/FR-0061：扫库与 EDT 回填之间可能隔着模态重解析，扫描时拿到的 PsiClass
                        // 可能已失效；回填前只剔除失效候选，有效路径的候选内容与顺序保持不变。
                        currentRows.addAll(dropInvalidCandidates(refreshed));
                    rebuildRows();
                }
            }, ModalityState.any());
        });
    }

    /** 同步内核不可包外层 ReadAction，只有重解析那一步持读锁。 */
    public List<TableRow> refreshCandidatesFromLibraries() {
        new EntityClassFinder(project).runLibrarySweepNow();
        return cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(
                () -> resolveCandidatesFromFinder());
    }

    /**
     * T4/FR-0061：EDT 回填前剔除已失效的候选 PsiClass（模态期重解析会打掉扫描时拿到的实例）。
     *
     * <p>纯函数、无副作用：只按 {@code isValid} 过滤每行的 candidates，行数/顺序/其它字段原样保留；
     * 全失效的行变成空候选行（{@code createCenterPanel} 本就支持无候选行），不额外改选择状态。</p>
     */
    public List<TableRow> dropInvalidCandidates(List<TableRow> rows) {
        List<TableRow> out = new java.util.ArrayList<>();
        for (TableRow row : rows) {
            List<PsiClass> valid = new java.util.ArrayList<>();
            for (PsiClass candidate : row.candidates) {
                if (candidate.isValid()) valid.add(candidate);
            }
            out.add(new TableRow(row.key, row.label, valid));
        }
        return out;
    }

    /** 按当前实体反查结果（含库缓存）重解析；须在 ReadAction 内调用。 */
    public List<TableRow> resolveCandidatesFromFinder() {
        List<TableRow> refreshed = new java.util.ArrayList<>();
        for (TableRow row : currentRows) {
            if (row.tableName == null) {
                refreshed.add(row);
            } else {
                List<PsiClass> candidates = new java.util.ArrayList<>();
                for (var candidate : SqlToJavaConverter.findCandidates(project, row.tableName)) {
                    candidates.add(candidate.psiClass());
                }
                refreshed.add(row.withCandidates(candidates));
            }
        }
        return refreshed;
    }

    /** 保留 selections（含用户清除的 null），只更新候选与行展示。 */
    private void rebuildRows() {
        if (rowsPanel == null) return;
        rowsPanel.removeAll();
        for (TableRow row : currentRows) rowsPanel.add(buildRow(row));
        rowsPanel.revalidate();
        rowsPanel.repaint();
    }

    private JPanel buildRow(TableRow row) {
        JBLabel selectedLabel = new JBLabel(" ");
        selectionLabels.put(row.key, selectedLabel);
        JPanel rowPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        rowPanel.setOpaque(false);
        JBLabel labelLabel = new JBLabel(row.label);
        labelLabel.setToolTipText(row.label);
        rowPanel.add(labelLabel);
        rowPanel.add(selectedLabel);
        JButton browse = new JButton(MpSqlVisualizerBundle.message("dialog.selectEntity.browse"));
        browse.addActionListener(e -> pickClass(row));
        rowPanel.add(browse);
        JButton clear = new JButton(CANCEL_ICON);
        clear.setBorderPainted(false);
        clear.setContentAreaFilled(false);
        clear.setFocusPainted(false);
        clear.setMargin(JBUI.insets(0));
        clear.setBorder(JBUI.Borders.empty());
        clear.setIconTextGap(0);
        clear.setPreferredSize(new Dimension(12, 12));
        clear.setMinimumSize(new Dimension(12, 12));
        clear.setMaximumSize(new Dimension(12, 12));
        clear.setToolTipText(MpSqlVisualizerBundle.message("reverse.panel.clearClass"));
        clear.addActionListener(e -> applySelection(row, null));
        rowPanel.add(clear);
        refreshRow(row, selectedLabel);
        return rowPanel;
    }

    /** 弹 Goto Class 选择器（IDE 标准类搜索弹窗）。 */
    private void pickClass(TableRow row) {
        ChooseByNamePopup popup = ChooseByNamePopup.createPopup(project, new GotoClassModel2(project), (PsiElement) null);
        popup.invoke(new ChooseByNamePopupComponent.Callback() {
            @Override
            public void elementChosen(Object element) {
                if (!(element instanceof PsiClass)) return;
                applySelection(row, (PsiClass) element);
            }

            @Override
            public void onClose() {
            }
        }, ModalityState.current(), false);
    }

    /**
     * 写入某行的选择并立即刷新该行标签（「选择…」回调、✕ 清空、测试缝共用的**唯一**写入口）。
     *
     * <p>抽出来是为了让「状态 + 显示」永远同步：任何改选择的路径都只走这里，不会出现只改
     * {@code selections} 而漏刷标签的情形（T-EntityDialogPreselectLabel 的教训）。</p>
     */
    private void applySelection(TableRow row, @Nullable PsiClass psiClass) {
        selections.put(row.key, psiClass);
        JBLabel label = selectionLabels.get(row.key);
        if (label == null) return;
        refreshRow(row, label);
    }

    /** 行显示刷新：有选中 → 类名（tooltip 全限定名）；无 → 灰字占位提示。 */
    private void refreshRow(TableRow row, JBLabel selectedLabel) {
        PsiClass selected = selections.get(row.key);
        if (selected != null) {
            Pair<String, String> info = resolveQualifiedNameForTest(selected);
            selectedLabel.setText(info != null ? info.getFirst() : "?");
            selectedLabel.setToolTipText(info != null ? info.getSecond() : null);
            selectedLabel.setForeground(UIUtil.getLabelForeground());
        } else {
            selectedLabel.setText(MpSqlVisualizerBundle.message("dialog.selectEntity.none"));
            selectedLabel.setToolTipText(null);
            selectedLabel.setForeground(UIUtil.getInactiveTextColor());
        }
    }

    /**
     * 解析 PsiClass 的显示名与全限定名（测试缝）。
     */
    @Nullable
    public Pair<String, String> resolveQualifiedNameForTest(PsiClass psiClass) {
        // Kotlin 无受检异常；Java 侧用 RuntimeException 作为 E，保持签名不向调用方传播受检异常
        return cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(
                new ThrowableComputable<Pair<String, String>, RuntimeException>() {
                    @Override
                    public Pair<String, String> compute() {
                        // T4/FR-0061：ReadAction 只给读权限，不保证实例仍活；先复核再读 name/qualifiedName。
                        if (!psiClass.isValid()) return null;
                        String name = psiClass.getName();
                        if (name == null) return null;
                        return new Pair<>(name, psiClass.getQualifiedName());
                    }
                });
    }

    @Override
    protected void doOKAction() {
        Map<String, PsiClass> result = new HashMap<>(selections);
        super.doOKAction();
        onConfirm.confirm(result);
    }

    /** 测试访问器：某行当前选中实体（无 → null）。 */
    public PsiClass selectedForTest(String key) {
        return selections.get(key);
    }

    /** 测试访问器：清除某行选择。 */
    public void clearSelectionForTest(String key) {
        TableRow row = null;
        for (TableRow r : currentRows) {
            if (r.key.equals(key)) { row = r; break; }
        }
        if (row == null) return;
        applySelection(row, null);
    }

    /**
     * 测试访问器：某行**显示层**标签文本（无该行 → null）。
     *
     * <p>为什么必须单开一个：既有用例只断言 {@link #selectedForTest}（状态），「状态对、标签错」的
     * 预选不刷新 bug（T-EntityDialogPreselectLabel）因此长期逃逸——显示层要能单独钉住。</p>
     */
    @Nullable
    public String selectionLabelForTest(String key) {
        JBLabel label = selectionLabels.get(key);
        return label != null ? label.getText() : null;
    }

    /** 测试访问器：某行标签的 tooltip（有选中 → 该实体全限定名）。 */
    @Nullable
    public String selectionLabelToolTipForTest(String key) {
        JBLabel label = selectionLabels.get(key);
        return label != null ? label.getToolTipText() : null;
    }

    /** 测试访问器：模拟「选择…」弹窗选中某类（与 Goto Class 回调同一路径）。 */
    public void selectForTest(String key, PsiClass psiClass) {
        TableRow row = null;
        for (TableRow r : currentRows) {
            if (r.key.equals(key)) { row = r; break; }
        }
        if (row == null) return;
        applySelection(row, psiClass);
    }

    public static final String MAIN_KEY = "";
    private static final Icon CANCEL_ICON = IconScaler.scale(AllIcons.Actions.Cancel, 12f / 16f);
    private static final int DIALOG_WIDTH = 560;
    private static final int ROW_HEIGHT = 40;
    private static final int DIALOG_PADDING = 20;
    private static final int DIALOG_MAX_HEIGHT = 360;
}
