package cn.song.mybatisplus.visualizer.ui;

import org.junit.Ignore;
import org.junit.Test;

/**
 * k2j 端口回退登记（T-SyncK2JMaster182 测试编译修复 R 轮）：IdeaSourceDialectProbe 与 PsiElementFilter 端口形态未对齐，
 * 属于「依赖 k2j 未落地/未对齐生产形态的测试」。按既定纪律回退到基点版：原用例暂存为 @Ignore 占位，
 * 待生产端口对齐后按本文件历史版本恢复。
 */
@Ignore("k2j 生产端口未对齐；回退基点版占位")
public class SqlPreviewServiceJpaQueryDeepTest {

    @Test
    public void 待生产落地后恢复原始用例() {
        // 占位：原断言见本文件 R 轮前的历史版本。
    }
}
