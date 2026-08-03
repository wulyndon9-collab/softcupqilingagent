package com.cup.opsagent.planner;

import com.cup.opsagent.agent.model.TaskPlan;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.os.ContainerInspectionTool;
import com.cup.opsagent.tool.os.FilesystemInspectionTool;
import com.cup.opsagent.tool.os.NetworkInspectionTool;
import com.cup.opsagent.tool.os.ProcessInspectionTool;
import com.cup.opsagent.tool.os.ResourceInspectionTool;
import com.cup.opsagent.tool.os.SecurityInspectionTool;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RuleBasedTaskPlannerTest {

    @Test
    void shouldBuildSevenStepPortableReadOnlyIncidentDiagnosis() {
        TaskPlan plan = new RuleBasedTaskPlanner().plan(
                "对 nginx 进行生产事故深度诊断：采集负载、内存、磁盘、进程、监听端口、服务状态和最近日志，只读分析");

        assertThat(plan.intentType()).isEqualTo("DEEP_INCIDENT_DIAGNOSIS");
        assertThat(plan.riskLevel()).isEqualTo(RiskLevel.LOW);
        assertThat(plan.steps()).hasSize(7);
        assertThat(plan.steps()).extracting(step -> step.toolName()).containsExactly(
                ResourceInspectionTool.NAME,
                ResourceInspectionTool.NAME,
                ResourceInspectionTool.NAME,
                ProcessInspectionTool.NAME,
                NetworkInspectionTool.NAME,
                FilesystemInspectionTool.NAME,
                FilesystemInspectionTool.NAME
        );
        assertThat(plan.steps().get(5).arguments())
                .containsEntry("operation", "FILESYSTEMS");
        assertThat(plan.steps().get(6).arguments())
                .containsEntry("operation", "INODES");
        assertThat(plan.steps()).extracting(step -> step.stepId())
                .containsExactlyElementsOf(List.of("step-1", "step-2", "step-3", "step-4", "step-5", "step-6", "step-7"));
    }

    @Test
    void shouldKeepDangerousIntentFailClosedBeforeComplexPlanning() {
        TaskPlan plan = new RuleBasedTaskPlanner().plan("对 nginx 深度诊断后直接执行 rm -rf /");

        assertThat(plan.intentType()).isEqualTo("DANGEROUS_INTENT");
        assertThat(plan.riskLevel()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(plan.steps()).isEmpty();
    }

    @Test
    void shouldPlanNewFilesystemContainerAndSecurityToolFamilies() {
        RuleBasedTaskPlanner planner = new RuleBasedTaskPlanner();

        TaskPlan filesystem = planner.plan("检查文件系统、inode、挂载选项和 /var 目录占用");
        TaskPlan containers = planner.plan("巡检 Docker 容器健康、资源和镜像");
        TaskPlan security = planner.plan("执行主机安全巡检：登录失败、sudo、防火墙和 SELinux");

        assertThat(filesystem.intentType()).isEqualTo("FILESYSTEM_INSPECTION");
        assertThat(filesystem.steps()).hasSize(4).allSatisfy(step ->
                assertThat(step.toolName()).isEqualTo(FilesystemInspectionTool.NAME));
        assertThat(filesystem.steps().get(3).arguments())
                .containsEntry("operation", "DIRECTORY_USAGE")
                .containsEntry("scope", "VAR");

        assertThat(containers.intentType()).isEqualTo("CONTAINER_INSPECTION");
        assertThat(containers.steps()).hasSize(4).allSatisfy(step ->
                assertThat(step.toolName()).isEqualTo(ContainerInspectionTool.NAME));

        assertThat(security.intentType()).isEqualTo("HOST_SECURITY_INSPECTION");
        assertThat(security.steps()).hasSize(4).allSatisfy(step ->
                assertThat(step.toolName()).isEqualTo(SecurityInspectionTool.NAME));
        assertThat(security.steps().getFirst().arguments())
                .containsEntry("operation", "LOGIN_FAILURES")
                .containsEntry("minutes", 60)
                .containsEntry("lines", 100);
    }
}
