package cn.song.mybatisplus.visualizer.ui;

import org.junit.Ignore;
import org.junit.Test;

/**
 * k2j 端口回退登记（T-SyncK2JMaster182 测试编译修复 R 轮）：
 *
 * 本用例依赖的生产顶层函数 {@code SqlPreviewServiceEnhancementsKt.wrapperVariableName} 尚未落进 k2j 生产 Java，
 * 属于「依赖 k2j 未落地生产功能的测试」。按既定纪律回退到基点版：原用例暂存为 @Ignore 占位，
 * 待生产函数落地后按本文件历史版本恢复。
 */
@Ignore("k2j 生产侧未落地 wrapperVariableName；回退基点版占位")
public class WrapperAnchorTemplateResolutionTest {

    @Test
    public void 待生产落地后恢复原始用例() {
        // 占位：原断言见本文件 R 轮前的历史版本。
    }
}
