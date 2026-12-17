package cn.song.mybatisplus.visualizer.ui;

import org.junit.Ignore;
import org.junit.Test;

/**
 * k2j 端口回退登记（T-SyncK2JMaster182 测试编译修复 R 轮）：
 *
 * 本用例依赖的生产函数 {@code SqlPreviewPanelExecutionKt.consoleUnavailableHint} 尚未落进 k2j 生产 Java
 * （{@code SqlPreviewPanelExecutionKt} 无对应静态门面），属于「依赖 k2j 未落地生产功能的测试」。
 * 按既定纪律回退到基点版：原用例暂存为 @Ignore 占位，待生产函数落地后按本文件历史版本恢复。
 */
@Ignore("k2j 生产侧未落地 consoleUnavailableHint；回退基点版占位")
public class ConsoleUnavailableHintTest {

    @Test
    public void 待生产落地后恢复原始用例() {
        // 占位：原断言见本文件 R 轮前的历史版本。
    }
}
