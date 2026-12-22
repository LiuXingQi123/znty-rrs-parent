package com.znty.rrs.service;

import com.znty.rrs.common.enums.HsMarketCode;
import com.znty.rrs.entity.bo.SysScheduledTaskBo;
import com.znty.rrs.entity.commonfile.CommonFileDto;
import com.znty.rrs.entity.schedule.HsPoolExportPoolDto;
import com.znty.rrs.entity.schedule.HsPoolExportRowDto;
import com.znty.rrs.mapper.HsPoolExcelExportMapper;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.schedule.ScheduledTaskResult;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 恒生池 Excel 导出任务单元测试。 */
public class HsPoolExcelExportServiceTest {

    /** 验证首次全量导出生成固定名称的主文件，并按叶子池和实际市场写入数据 */
    @Test
    public void firstFullExportShouldCreateFixedFileAndSplitMarkets() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-export-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            SysScheduledTaskBo task = task("恒生池全量数据导出", null);
            when(taskMapper.queryTaskByCode(HsPoolFullExcelExportService.TASK_CODE)).thenReturn(task);
            HsPoolExportPoolDto bondPool = pool(1L, "恒生债池");
            HsPoolExportPoolDto emptyPool = pool(2L, "恒生空池");
            when(exportMapper.queryExportPoolList(null))
                    .thenReturn(Arrays.asList(bondPool, emptyPool, pool(3L, null)));
            HsPoolExportRowDto exportRow = row(1L);
            when(exportMapper.queryFullExportRowList(Arrays.asList(1L, 2L), false))
                    .thenReturn(Collections.singletonList(exportRow));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getAffectedCount()).isEqualTo(1);
            verify(exportMapper).queryFullExportRowList(Arrays.asList(1L, 2L), false);
            String filePath = result.getMessage().substring(result.getMessage().indexOf('：') + 1);
            assertThat(Paths.get(filePath).isAbsolute()).isTrue();
            assertThat(Paths.get(filePath).getFileName().toString()).isEqualTo("hs_pool_full.xlsx");
            assertThat(Paths.get(filePath).getParent().getFileName().toString()).matches("\\d{8}");
            Path firstBackup = Paths.get(result.getDetailLog().split("，历史备份=", 2)[1].split("，Sheet=", 2)[0]);
            assertThat(firstBackup.getParent()).isEqualTo(Paths.get(filePath).getParent().resolve("bak"));
            assertThat(firstBackup.getFileName().toString()).matches("hs_pool_full_\\d{8}_\\d{6}(_\\d+)?\\.xlsx");
            assertThat(Files.readAllBytes(firstBackup)).isEqualTo(Files.readAllBytes(Paths.get(filePath)));
            try (XSSFWorkbook workbook = new XSSFWorkbook(new FileInputStream(filePath))) {
                assertThat(workbook.getNumberOfSheets()).isEqualTo(2);
                assertThat(workbook.getSheet("恒生债池").getRow(0).getCell(0).getStringCellValue()).isEqualTo("证券名称");
                assertThat(workbook.getSheet("恒生债池").getRow(0).getCell(2).getStringCellValue()).isEqualTo("操作类型");
                assertThat(workbook.getSheet("恒生债池").getColumnWidth(0)).isEqualTo(25 * 256);
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(0).getStringCellValue()).isEqualTo("测试债");
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(1).getStringCellValue()).isEqualTo("110001");
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(3).getStringCellValue()).isEqualTo("1");
                assertThat(workbook.getSheet("恒生债池").getLastRowNum()).isEqualTo(1);
                assertThat(workbook.getSheet("恒生空池").getLastRowNum()).isZero();
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证同日多次导出覆盖固定主文件，且每次执行都会将本次文件备份至 bak 目录 */
    @Test
    public void repeatedFullExportsShouldReplaceFixedFileAndKeepPreviousVersions() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-export-history-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(exportMapper.queryExportPoolList(null)).thenReturn(Collections.singletonList(pool(1L, "恒生债池")));
            HsPoolExportRowDto secondRow = row();
            secondRow.setSecurityShortName("第二版测试债");
            HsPoolExportRowDto thirdRow = row();
            thirdRow.setSecurityShortName("第三版测试债");
            when(exportMapper.queryFullExportRowList(Collections.singletonList(1L), false))
                    .thenReturn(Collections.singletonList(row(1L)))
                    .thenReturn(Collections.singletonList(secondRow))
                    .thenReturn(Collections.singletonList(thirdRow));

            ScheduledTaskResult first = service.execute();
            assertThat(first.isSuccess()).isTrue();
            Path filePath = Paths.get(first.getMessage().substring(first.getMessage().indexOf('：') + 1));
            byte[] firstVersion = Files.readAllBytes(filePath);

            ScheduledTaskResult second = service.execute();
            assertThat(second.isSuccess()).isTrue();
            assertThat(second.getMessage()).isEqualTo(first.getMessage());
            byte[] secondVersion = Files.readAllBytes(filePath);
            assertThat(secondVersion).isNotEqualTo(firstVersion);

            ScheduledTaskResult third = service.execute();
            assertThat(third.isSuccess()).isTrue();
            assertThat(third.getMessage()).isEqualTo(first.getMessage());
            byte[] thirdVersion = Files.readAllBytes(filePath);
            assertThat(thirdVersion).isNotEqualTo(secondVersion);

            Path firstBackup = Paths.get(first.getDetailLog().split("，历史备份=", 2)[1].split("，Sheet=", 2)[0]);
            Path secondBackup = Paths.get(second.getDetailLog().split("，历史备份=", 2)[1].split("，Sheet=", 2)[0]);
            Path thirdBackup = Paths.get(third.getDetailLog().split("，历史备份=", 2)[1].split("，Sheet=", 2)[0]);
            assertThat(firstBackup).isNotEqualTo(secondBackup);
            assertThat(secondBackup).isNotEqualTo(thirdBackup);
            assertThat(firstBackup.getParent()).isEqualTo(filePath.getParent().resolve("bak"));
            assertThat(secondBackup.getParent()).isEqualTo(firstBackup.getParent());
            assertThat(thirdBackup.getParent()).isEqualTo(firstBackup.getParent());
            assertThat(firstBackup.getFileName().toString()).matches("hs_pool_full_\\d{8}_\\d{6}(_\\d+)?\\.xlsx");
            assertThat(Files.readAllBytes(firstBackup)).isEqualTo(firstVersion);
            assertThat(Files.readAllBytes(secondBackup)).isEqualTo(secondVersion);
            assertThat(Files.readAllBytes(thirdBackup)).isEqualTo(thirdVersion);
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证无法创建历史备份时，当前主文件保留且临时文件被清理 */
    @Test
    public void failedBackupShouldKeepCurrentWorkbook() throws Exception {
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-export-backup-failure-test");
        try {
            inject(service, mock(HsPoolExcelExportMapper.class), mock(ScheduledTaskMapper.class), outputDir);
            ScheduledTaskResult first = service.execute();
            assertThat(first.isSuccess()).isTrue();
            Path filePath = Paths.get(first.getMessage().substring(first.getMessage().indexOf('：') + 1));
            byte[] currentVersion = Files.readAllBytes(filePath);
            deleteDirectory(filePath.resolveSibling("bak"));
            Files.write(filePath.resolveSibling("bak"), new byte[0]);

            ScheduledTaskResult failed = service.execute();

            assertThat(failed.isSuccess()).isFalse();
            assertThat(Files.readAllBytes(filePath)).isEqualTo(currentVersion);
            try (Stream<Path> files = Files.list(filePath.getParent())) {
                assertThat(files).containsExactlyInAnyOrder(filePath, filePath.resolveSibling("bak"));
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证含已到期全量任务使用包含到期数据口径并生成独立文件名。 */
    @Test
    public void fullIncludingExpiredExportShouldUseIncludingExpiredQuery() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullIncludingExpiredExcelExportService service =
                new HsPoolFullIncludingExpiredExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-full-including-expired-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolFullIncludingExpiredExcelExportService.TASK_CODE))
                    .thenReturn(task("恒生池全量数据导出（含已到期）", null));
            when(exportMapper.queryExportPoolList(null))
                    .thenReturn(Collections.singletonList(pool(1L, "恒生债池")));
            when(exportMapper.queryFullExportRowList(Collections.singletonList(1L), true))
                    .thenReturn(Collections.singletonList(row(1L)));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            verify(exportMapper).queryFullExportRowList(Collections.singletonList(1L), true);
            String filePath = result.getMessage().substring(result.getMessage().indexOf('：') + 1);
            assertThat(Paths.get(filePath).getFileName().toString())
                    .isEqualTo("hs_pool_full_including_expired.xlsx");
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证首次增量使用配置时间作为窗口下界，并导出调出删除记录。 */
    @Test
    public void firstIncrementExportShouldUseConfiguredInitialWindow() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolIncrementExcelExportService service = new HsPoolIncrementExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-first-increment-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            String initialText = "2026-08-01 00:00:00";
            Date initialTime = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(initialText);
            SysScheduledTaskBo task = task("恒生池增量数据导出",
                    "{\"lookbackDays\":-999,\"initialStartTime\":\"" + initialText + "\"}");
            when(taskMapper.queryTaskByCode(HsPoolIncrementExcelExportService.TASK_CODE)).thenReturn(task);
            HsPoolExportPoolDto bondPool = pool(1L, "恒生债池");
            when(exportMapper.queryExportPoolList(null)).thenReturn(Collections.singletonList(bondPool));
            HsPoolExportRowDto exportRow = row();
            exportRow.setOperationType("删除");
            when(exportMapper.queryIncrementExportRowList(eq(Collections.singletonList(1L)), eq(initialTime), any(Date.class), eq(false)))
                    .thenReturn(Collections.singletonList(exportRow));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getMessage()).contains("首次增量");
            verify(exportMapper).queryIncrementExportRowList(eq(Collections.singletonList(1L)), eq(initialTime), any(Date.class), eq(false));
            verify(exportMapper, never()).queryFullExportRowList(anyList(), eq(false));
            String filePath = result.getMessage().substring(result.getMessage().indexOf('：') + 1);
            assertThat(Paths.get(filePath).getFileName().toString()).isEqualTo("hs_pool_increment.xlsx");
            try (XSSFWorkbook workbook = new XSSFWorkbook(new FileInputStream(filePath))) {
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(2).getStringCellValue()).isEqualTo("删除");
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(1).getStringCellValue()).isEqualTo("110001");
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(3).getStringCellValue()).isEqualTo("1");
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证显式开启后，恒生池名称为空时使用完整池名，竖线拆分多个 Sheet */
    @Test
    public void blankHsPoolNameShouldFallbackAndPipeShouldCreateMultipleSheets() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-name-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolFullExcelExportService.TASK_CODE))
                    .thenReturn(task("恒生池全量数据导出", "{\"exportPoolWithoutHsName\":true}"));
            HsPoolExportPoolDto fallbackPool = pool(1L, null);
            fallbackPool.setPoolFullName("投资池/债券池");
            HsPoolExportPoolDto multiNamePool = pool(2L, "恒生池A|恒生池B");
            when(exportMapper.queryExportPoolList(null)).thenReturn(Arrays.asList(fallbackPool, multiNamePool));
            when(exportMapper.queryFullExportRowList(anyList(), eq(false))).thenReturn(Collections.emptyList());

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            String filePath = result.getMessage().substring(result.getMessage().indexOf('：') + 1);
            try (XSSFWorkbook workbook = new XSSFWorkbook(new FileInputStream(filePath))) {
                assertThat(workbook.getSheet("投资池_债券池")).isNotNull();
                assertThat(workbook.getSheet("恒生池A")).isNotNull();
                assertThat(workbook.getSheet("恒生池B")).isNotNull();
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证同名 Sheet 合并而不失败，并在过程日志标注冲突池。 */
    @Test
    public void duplicateHsPoolNameShouldMergeAndWriteWarning() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-duplicate-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolFullExcelExportService.TASK_CODE))
                    .thenReturn(task("恒生池全量数据导出", null));
            HsPoolExportPoolDto firstPool = pool(1L, "恒生债池");
            firstPool.setPoolName("债券池一");
            HsPoolExportPoolDto secondPool = pool(2L, "恒生债池");
            secondPool.setPoolName("债券池二");
            when(exportMapper.queryExportPoolList(null)).thenReturn(Arrays.asList(firstPool, secondPool));
            HsPoolExportRowDto secondRow = row(2L);
            secondRow.setSecurityShortName("测试债二");
            secondRow.setSecurityCode("110002.SH");
            when(exportMapper.queryFullExportRowList(Arrays.asList(1L, 2L), false))
                    .thenReturn(Arrays.asList(row(1L), secondRow));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getDetailLog()).contains("Sheet 名称重复", "1-债券池一", "2-债券池二");
            String filePath = result.getMessage().substring(result.getMessage().indexOf('：') + 1);
            try (XSSFWorkbook workbook = new XSSFWorkbook(new FileInputStream(filePath))) {
                assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
                assertThat(workbook.getSheet("恒生债池").getLastRowNum()).isEqualTo(2);
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证后续增量继续使用上一次成功执行开始时间作为水位线。 */
    @Test
    public void incrementExportShouldUseLastSuccessStartTimeAsWatermark() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolIncrementExcelExportService service = new HsPoolIncrementExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-increment-test");
        try {
            Date watermark = new Date(System.currentTimeMillis() - 60000L);
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolIncrementExcelExportService.TASK_CODE))
                    .thenReturn(task("恒生池增量数据导出", "{\"lookbackDays\":-999}"));
            when(taskMapper.queryLastSuccessStartTime(HsPoolIncrementExcelExportService.TASK_CODE))
                    .thenReturn(watermark);
            HsPoolExportPoolDto bondPool = pool(1L, "恒生债池");
            when(exportMapper.queryExportPoolList(null)).thenReturn(Collections.singletonList(bondPool));
            when(exportMapper.queryIncrementExportRowList(eq(Collections.singletonList(1L)), eq(watermark), any(Date.class), eq(false)))
                    .thenReturn(Collections.singletonList(row(1L)));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            verify(exportMapper).queryIncrementExportRowList(eq(Collections.singletonList(1L)), eq(watermark), any(Date.class), eq(false));
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证 poolIds 和关闭空池参数会传递池范围并跳过空 Sheet。 */
    @Test
    public void configuredPoolIdsAndDisabledEmptyPoolShouldLimitSheets() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-params-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolFullExcelExportService.TASK_CODE)).thenReturn(task(
                    "恒生池全量数据导出", "{\"poolIds\":[15,16],\"exportEmptyPool\":false}"));
            HsPoolExportPoolDto emptyPool = pool(15L, "空池");
            when(exportMapper.queryExportPoolList(Arrays.asList(15L, 16L)))
                    .thenReturn(Collections.singletonList(emptyPool));
            when(exportMapper.queryFullExportRowList(Collections.singletonList(15L), false))
                    .thenReturn(Collections.emptyList());

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            verify(exportMapper).queryExportPoolList(Arrays.asList(15L, 16L));
            assertThat(result.getDetailLog()).contains("已跳过 Sheet");
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证三个任务记录名称为空的池，只查询和导出已命名的池 */
    @Test
    public void scheduledExportsShouldSkipPoolsWithoutHsNameWhenDisabled() throws Exception {
        Path outputDir = Files.createTempDirectory("hs-pool-configured-name-test");
        try {
            List<AbstractHsPoolExcelExportService> services = Arrays.asList(new HsPoolFullExcelExportService(),
                    new HsPoolFullIncludingExpiredExcelExportService(), new HsPoolIncrementExcelExportService());
            List<Long> poolIds = Arrays.asList(1L, 2L, 3L, 4L);
            Date initialTime = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse("2026-08-01 00:00:00");
            for (AbstractHsPoolExcelExportService service : services) {
                HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
                ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
                inject(service, exportMapper, taskMapper, outputDir);
                when(taskMapper.queryTaskByCode(service.getTaskCode())).thenReturn(task("恒生池导出",
                        "{\"poolIds\":[1,2,3,4],\"exportEmptyPool\":true,\"exportPoolWithoutHsName\":false,"
                                + "\"lookbackDays\":-999,\"initialStartTime\":\"2026-08-01 00:00:00\"}"));
                when(exportMapper.queryExportPoolList(poolIds)).thenReturn(Arrays.asList(
                        pool(1L, null), pool(2L, ""), pool(3L, "  "), pool(4L, "已命名空池")));

                ScheduledTaskResult result = service.execute();

                assertThat(result.isSuccess()).as(service.getTaskCode()).isTrue();
                assertThat(result.getDetailLog()).contains(
                        "投资池 1-池1：恒生池名称为空，已跳过导出",
                        "投资池 2-池2：恒生池名称为空，已跳过导出",
                        "投资池 3-池3：恒生池名称为空，已跳过导出"
                ).doesNotContain("投资池 4-池4：恒生池名称为空，已跳过导出");
                verify(exportMapper).queryExportPoolList(poolIds);
                if (service.isIncrement()) {
                    verify(exportMapper).queryIncrementExportRowList(
                            eq(Collections.singletonList(4L)), eq(initialTime), any(Date.class), eq(false));
                } else {
                    verify(exportMapper).queryFullExportRowList(
                            Collections.singletonList(4L), service.includeExpiredForFullExport());
                }
                verifyNoMoreInteractions(exportMapper);
                String filePath = result.getMessage().substring(result.getMessage().indexOf('：') + 1);
                try (XSSFWorkbook workbook = new XSSFWorkbook(new FileInputStream(filePath))) {
                    assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
                    assertThat(workbook.getSheetAt(0).getSheetName()).isEqualTo("已命名空池");
                    assertThat(workbook.getSheetAt(0).getLastRowNum()).isZero();
                }
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证名称开关使用非布尔值时，在查询投资池前报错 */
    @Test
    public void scheduledExportShouldRejectNonBooleanHsNameOption() {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        inject(service, exportMapper, taskMapper, Paths.get("target"));
        when(taskMapper.queryTaskByCode(service.getTaskCode()))
                .thenReturn(task("恒生池全量数据导出", "{\"exportPoolWithoutHsName\":\"false\"}"));

        ScheduledTaskResult result = service.execute();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getMessage()).contains("exportPoolWithoutHsName 必须为布尔值");
        verifyNoInteractions(exportMapper);
    }

    /** 验证交易日列表为空时暂不启用过滤，增量任务仍正常执行。 */
    @Test
    public void incrementExportShouldContinueWhenTradeDayListIsEmpty() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolIncrementExcelExportService service = new HsPoolIncrementExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-trade-day-test");
        try {
            Date watermark = new Date(System.currentTimeMillis() - 60000L);
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolIncrementExcelExportService.TASK_CODE))
                    .thenReturn(task("恒生池增量数据导出", "{\"lookbackDays\":-1}"));
            when(taskMapper.queryLastSuccessStartTime(HsPoolIncrementExcelExportService.TASK_CODE))
                    .thenReturn(watermark);
            when(exportMapper.queryExportPoolList(null)).thenReturn(Collections.singletonList(pool(1L, "恒生债池")));
            when(exportMapper.queryIncrementExportRowList(eq(Collections.singletonList(1L)), eq(watermark), any(Date.class), eq(false)))
                    .thenReturn(Collections.singletonList(row(1L)));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            verify(exportMapper).queryIncrementExportRowList(eq(Collections.singletonList(1L)), eq(watermark), any(Date.class), eq(false));
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证未配置 lookbackDays 时默认按 14 天前自然日 00:00:00 闭区间回溯，无需 initialStartTime */
    @Test
    public void incrementExportShouldDefaultToFourteenLookbackDaysAtMidnight() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolIncrementExcelExportService service = new HsPoolIncrementExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-lookback-default-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(taskMapper.queryTaskByCode(HsPoolIncrementExcelExportService.TASK_CODE))
                    .thenReturn(task("恒生池增量数据导出", null));
            when(exportMapper.queryExportPoolList(null)).thenReturn(Collections.singletonList(pool(1L, "恒生债池")));
            ZoneId shanghai = ZoneId.of("Asia/Shanghai");
            Date expectedStart = Date.from(LocalDate.now(shanghai).minusDays(14).atStartOfDay(shanghai).toInstant());
            when(exportMapper.queryIncrementExportRowList(
                    eq(Collections.singletonList(1L)), eq(expectedStart), any(Date.class), eq(true)))
                    .thenReturn(Collections.singletonList(row(1L)));

            ScheduledTaskResult result = service.execute();

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getDetailLog()).contains("（近14天）");
            verify(exportMapper).queryIncrementExportRowList(
                    eq(Collections.singletonList(1L)), eq(expectedStart), any(Date.class), eq(true));
            verify(taskMapper, never()).queryLastSuccessStartTime(any());
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证 lookbackDays 支持 0（当天 00:00:00）与正整数（如 1 表示昨天 00:00:00） */
    @Test
    public void incrementExportShouldSupportZeroAndCustomLookbackDays() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolIncrementExcelExportService service = new HsPoolIncrementExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-lookback-custom-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            ZoneId shanghai = ZoneId.of("Asia/Shanghai");
            when(exportMapper.queryExportPoolList(null)).thenReturn(Collections.singletonList(pool(1L, "恒生债池")));
            for (int days : new int[]{0, 1}) {
                Date expectedStart = Date.from(LocalDate.now(shanghai).minusDays(days).atStartOfDay(shanghai).toInstant());
                when(taskMapper.queryTaskByCode(HsPoolIncrementExcelExportService.TASK_CODE))
                        .thenReturn(task("恒生池增量数据导出", "{\"lookbackDays\":" + days + "}"));
                when(exportMapper.queryIncrementExportRowList(
                        eq(Collections.singletonList(1L)), eq(expectedStart), any(Date.class), eq(true)))
                        .thenReturn(Collections.emptyList());

                ScheduledTaskResult result = service.execute();

                assertThat(result.isSuccess()).isTrue();
                assertThat(result.getDetailLog()).contains("（近" + days + "天）");
                verify(exportMapper).queryIncrementExportRowList(
                        eq(Collections.singletonList(1L)), eq(expectedStart), any(Date.class), eq(true));
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证 lookbackDays 非整数时直接报错拦截 */
    @Test
    public void incrementExportShouldRejectNonIntegerLookbackDays() {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolIncrementExcelExportService service = new HsPoolIncrementExcelExportService();
        inject(service, exportMapper, taskMapper, Paths.get("target"));
        when(taskMapper.queryTaskByCode(HsPoolIncrementExcelExportService.TASK_CODE))
                .thenReturn(task("恒生池增量数据导出", "{\"lookbackDays\":\"14\"}"));

        ScheduledTaskResult result = service.execute();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getMessage()).contains("lookbackDays 必须为整数");
        verifyNoInteractions(exportMapper);
    }

    /** 验证手动导出直接返回可下载的 Base64 工作簿，不写服务器目录。 */
    @Test
    public void manualExportShouldReturnDownloadableWorkbook() throws Exception {
        HsPoolExcelExportMapper exportMapper = mock(HsPoolExcelExportMapper.class);
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        HsPoolFullExcelExportService service = new HsPoolFullExcelExportService();
        Path outputDir = Files.createTempDirectory("hs-pool-manual-test");
        try {
            inject(service, exportMapper, taskMapper, outputDir);
            when(exportMapper.queryExportPoolList(Collections.singletonList(15L)))
                    .thenReturn(Collections.singletonList(pool(15L, "恒生债池")));
            HsPoolExportRowDto exportRow = row(15L);
            HsPoolExportRowDto sz = row(15L); sz.setSecurityCode("220001.SZ");
            HsPoolExportRowDto ib = row(15L); ib.setSecurityCode("112001.IB");
            HsPoolExportRowDto bj = row(15L); bj.setSecurityCode("830001.BJ");
            HsPoolExportRowDto hk = row(15L); hk.setSecurityCode("00700.HK");
            HsPoolExportRowDto otc = row(15L); otc.setSecurityCode("OTC001.OTC");
            HsPoolExportRowDto jwcw = row(15L); jwcw.setSecurityCode("JW0001.JW");
            HsPoolExportRowDto other = row(15L); other.setSecurityCode("US0001.N");
            HsPoolExportRowDto unknown = row(15L); unknown.setSecurityCode("UNK001.XX");
            HsPoolExportRowDto missing = row(15L); missing.setSecurityCode("MISS01.XX");
            when(exportMapper.queryFullExportRowList(Collections.singletonList(15L), false))
                    .thenReturn(Arrays.asList(exportRow, sz, ib, bj, hk, otc, jwcw, other, unknown, missing));
            Date endTime = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse("2026-08-31 10:30:00");

            CommonFileDto file = service.exportManual(Collections.singletonList(15L), null, endTime);

            assertThat(file.getFileName()).isEqualTo("hs_pool_full_20260831_103000.xlsx");
            assertThat(file.getContentType())
                    .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            byte[] bytes = Base64.getDecoder().decode(file.getContentBase64());
            assertThat(file.getFileSize()).isEqualTo((long) bytes.length);
            try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                assertThat(workbook.getSheet("恒生债池").getRow(0).getCell(0).getStringCellValue())
                        .isEqualTo("证券名称");
                assertThat(workbook.getSheet("恒生债池").getLastRowNum()).isEqualTo(10);
                assertThat(workbook.getSheet("恒生债池").getRow(1).getCell(3).getStringCellValue()).isEqualTo("1");
                assertThat(workbook.getSheet("恒生债池").getRow(2).getCell(3).getStringCellValue()).isEqualTo("2");
                assertThat(workbook.getSheet("恒生债池").getRow(3).getCell(3).getStringCellValue()).isEqualTo("5");
                assertThat(workbook.getSheet("恒生债池").getRow(4).getCell(3).getStringCellValue()).isEqualTo("r");
                assertThat(workbook.getSheet("恒生债池").getRow(5).getCell(3).getStringCellValue()).isEqualTo("o");
                assertThat(workbook.getSheet("恒生债池").getRow(6).getCell(3).getStringCellValue()).isEqualTo("6");
                assertThat(workbook.getSheet("恒生债池").getRow(7).getCell(3).getStringCellValue()).isEqualTo("400");
                assertThat(workbook.getSheet("恒生债池").getRow(8).getCell(1).getStringCellValue()).isEqualTo("US0001");
                assertThat(workbook.getSheet("恒生债池").getRow(8).getCell(3).getStringCellValue()).isEqualTo("99999");
                assertThat(workbook.getSheet("恒生债池").getRow(9).getCell(3).getStringCellValue()).isEqualTo("0");
                assertThat(workbook.getSheet("恒生债池").getRow(10).getCell(3).getStringCellValue()).isEqualTo("0");
            }
            try (Stream<Path> paths = Files.list(outputDir)) {
                assertThat(paths.count()).isZero();
            }
        } finally {
            deleteDirectory(outputDir);
        }
    }

    /** 验证恒生全量导出按主档状态排除到期普通证券 */
    @Test
    public void fullExportSqlShouldApplyOnlyOrdinarySecurityStatus() throws Exception {
        String resource = "mapper/HsPoolExcelExportMapper.xml";
        Configuration configuration = new Configuration();
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, configuration, resource, configuration.getSqlFragments()).parse();
        }
        String statement = HsPoolExcelExportMapper.class.getName() + ".queryFullExportRowList";
        Map<String, Object> params = new HashMap<>();
        params.put("poolIds", Arrays.asList(15L, 16L));
        params.put("includeExpired", false);
        String excludingExpiredSql = configuration.getMappedStatement(statement).getBoundSql(params).getSql();
        assertThat(excludingExpiredSql)
                .contains("target_pool_id AS poolId")
                .contains("ips.target_pool_id IN")
                .contains("LEFT JOIN rrs_securityinfo si")
                .contains("LEFT JOIN dict_security_type dst")
                .contains("dst.category_type != 'company'")
                .contains("si.security_status != 'D'")
                .doesNotContain("dst.category_type = 'bond'", "IS NULL", "delist_date", "maturity_date");
        assertThat(excludingExpiredSql.substring(excludingExpiredSql.indexOf("UNION ALL")))
                .doesNotContain("security_status");

        params.put("includeExpired", true);
        String includingExpiredSql = configuration.getMappedStatement(statement).getBoundSql(params).getSql();
        assertThat(includingExpiredSql).doesNotContain("security_status", "delist_date", "maturity_date");
    }

    /** 验证恒生市场编码与外部市场定义一致。 */
    @Test
    public void hsMarketCodeShouldMatchExternalDefinition() {
        assertThat(Arrays.stream(HsMarketCode.values()).map(HsMarketCode::getCode))
                .containsExactly("0", "1", "2", "3", "4", "5", "6", "250", "400", "10200", "10300",
                        "10400", "10500", "10600", "10700", "10800", "10900", "11000", "20100", "20200",
                        "20300", "30100", "50100", "99999");
    }

    /** 注入任务测试依赖。 */
    private void inject(AbstractHsPoolExcelExportService service, HsPoolExcelExportMapper exportMapper,
                        ScheduledTaskMapper taskMapper, Path outputDir) {
        SecurityMarketService markets = mock(SecurityMarketService.class);
        when(markets.queryRawMarketCodeMap(org.mockito.ArgumentMatchers.anyList())).thenAnswer(invocation -> {
            Map<String, String> values = new HashMap<>();
            for (String code : (List<String>) invocation.getArgument(0)) {
                if ("MISS01.XX".equals(code)) {
                    continue;
                }
                String market = "112001.IB".equals(code) ? "NIB"
                        : "220001.SZ".equals(code) ? "SZSE"
                        : "830001.BJ".equals(code) ? "BSE"
                        : "00700.HK".equals(code) ? "HKEX"
                        : "OTC001.OTC".equals(code) ? "OTC"
                        : "JW0001.JW".equals(code) ? "JWCW"
                        : "US0001.N".equals(code) ? "OTHER"
                        : "UNK001.XX".equals(code) ? "UNKNOWN" : "SSE";
                values.put(code, market);
            }
            return values;
        });
        ReflectionTestUtils.setField(service, "securityMarketService", markets);
        ReflectionTestUtils.setField(service, "hsPoolExcelExportMapper", exportMapper);
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", taskMapper);
        ReflectionTestUtils.setField(service, "defaultOutputDir", outputDir.toString());
    }

    /** 构造任务配置。 */
    private SysScheduledTaskBo task(String taskName, String paramJson) {
        SysScheduledTaskBo task = new SysScheduledTaskBo();
        task.setTaskName(taskName);
        task.setParamJson(paramJson);
        return task;
    }

    /** 构造叶子投资池。 */
    private HsPoolExportPoolDto pool(Long poolId, String hsPoolName) {
        HsPoolExportPoolDto pool = new HsPoolExportPoolDto();
        pool.setPoolId(poolId);
        pool.setPoolName("池" + poolId);
        pool.setPoolFullName("投资池/池" + poolId);
        pool.setHsPoolName(hsPoolName);
        return pool;
    }

    /** 构造一条实际沪市在池证券。 */
    private HsPoolExportRowDto row() {
        return row(1L);
    }

    /** 构造指定投资池的实际沪市在池证券。 */
    private HsPoolExportRowDto row(Long poolId) {
        HsPoolExportRowDto row = new HsPoolExportRowDto();
        row.setPoolId(poolId);
        row.setSecurityShortName("测试债");
        row.setSecurityCode("110001.SH");
        return row;
    }

    /** 清理测试临时导出目录。 */
    private void deleteDirectory(Path directory) throws Exception {
        if (Files.exists(directory)) {
            try (Stream<Path> paths = Files.walk(directory)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
