package com.znty.rrs.service;

import com.znty.rrs.common.util.ExcelImportHelper;
import com.znty.rrs.entity.commonfile.CommonFileDto;
import com.znty.rrs.entity.commonfile.CommonFileReq;
import com.znty.rrs.exception.BizException;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 公共文件服务测试（读取 classpath 模板）
 */
public class CommonFileServiceTest {

    private final CommonFileService service = new CommonFileService();

    @Test
    public void downloadTemplate_SecurityPoolImport_ReturnsBytes() {
        CommonFileReq req = new CommonFileReq();
        req.setTemplateCode("security_pool_import");
        CommonFileDto dto = service.downloadTemplate(req);
        assertNotNull(dto);
        assertNotNull(dto.getContentBase64());
        assertTrue(dto.getContentBase64().length() > 0);
        assertTrue(dto.getFileSize() != null && dto.getFileSize() > 0);
    }

    /** 主体模板在子池后增加信用代码列，保留示例及代码文本格式。 */
    @Test
    public void downloadCompanyTemplateShouldExposeCreditCodeAsThirdColumn() throws Exception {
        CommonFileReq req = new CommonFileReq();
        req.setTemplateCode("company_pool_import");
        CommonFileDto dto = service.downloadTemplate(req);
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(Base64.getDecoder().decode(dto.getContentBase64())))) {
            Sheet sheet = book.getSheetAt(0);
            String[] headers = {"父池名称", "子池名称", "统一社会信用代码", "主体全称", "主体代码"};
            assertEquals(5, sheet.getRow(0).getLastCellNum());
            for (int column = 0; column < headers.length; column++) {
                assertEquals(headers[column], sheet.getRow(0).getCell(column).getStringCellValue());
            }
            for (int row : new int[]{1, sheet.getLastRowNum()}) {
                assertEquals("@", sheet.getRow(row).getCell(2).getCellStyle().getDataFormatString());
                assertEquals("@", sheet.getRow(row).getCell(4).getCellStyle().getDataFormatString());
            }
            assertEquals("某省交通投资集团有限公司", sheet.getRow(1).getCell(3).getStringCellValue());
            assertEquals("C10001", sheet.getRow(1).getCell(4).getStringCellValue());
        }
    }

    /** 验证 CRMW 池导入模板可从 classpath 正常读取。 */
    @Test
    public void downloadTemplateShouldReturnCrmwPoolImportBytes() {
        CommonFileReq req = new CommonFileReq();
        req.setTemplateCode("crmw_pool_import");
        CommonFileDto dto = service.downloadTemplate(req);
        assertNotNull(dto);
        assertNotNull(dto.getContentBase64());
        assertTrue(dto.getContentBase64().length() > 0);
        assertTrue(dto.getFileSize() != null && dto.getFileSize() > 0);
    }

    /** 基金模板须可下载且首表固定七列，说明位于第二表。 */
    @Test
    public void downloadFundTemplateShouldExposeSevenHeadersAndValidation() throws Exception {
        CommonFileReq req = new CommonFileReq();
        req.setTemplateCode("fund_pool_import");
        CommonFileDto dto = service.downloadTemplate(req);
        assertEquals("fund_pool_import.xlsx", dto.getFileName());
        byte[] bytes = Base64.getDecoder().decode(dto.getContentBase64());
        assertEquals(bytes.length, dto.getFileSize().longValue());
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            String[] headers = {"父池名称", "子池名称", "基金名称", "基金代码", "基金评分", "基金投资类型", "风管领导审批"};
            assertEquals(7, workbook.getSheetAt(0).getRow(0).getLastCellNum());
            for (int column = 0; column < headers.length; column++) {
                assertEquals(headers[column], workbook.getSheetAt(0).getRow(0).getCell(column).getStringCellValue());
            }
            assertEquals("填写说明", workbook.getSheetAt(1).getSheetName());
            assertTrue(workbook.getSheetAt(0).getDataValidations().size() >= 2);
        }
    }

    /** 股票模板固定四列、附说明页并保留文本股票代码格式。 */
    @Test public void downloadStockTemplateShouldExposeFourHeadersAndTextCodes() throws Exception {
        CommonFileReq req = new CommonFileReq(); req.setTemplateCode("stock_pool_import");
        CommonFileDto dto = service.downloadTemplate(req);
        assertEquals("stock_pool_import.xlsx", dto.getFileName());
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(Base64.getDecoder().decode(dto.getContentBase64())))) {
            String[] headers = {"父池名称", "子池名称", "股票名称", "股票代码"};
            assertEquals(4, book.getSheetAt(0).getRow(0).getLastCellNum());
            for (int column = 0; column < 4; column++) {
                assertEquals(headers[column], book.getSheetAt(0).getRow(0).getCell(column).getStringCellValue());
            }
            assertEquals("@", book.getSheetAt(0).getRow(1).getCell(3).getCellStyle().getDataFormatString());
            Sheet guide = book.getSheetAt(1);
            assertEquals("填写说明", guide.getSheetName());
            assertTrue(guide.getRow(13).getCell(1).getStringCellValue().contains("预期可调整"));
            assertTrue(guide.getRow(14).getCell(1).getStringCellValue().contains("预期可调整"));
            assertTrue(guide.getRow(15).getCell(1).getStringCellValue().contains("预期失败"));
        }
    }

    @Test
    public void downloadStockTemplateShouldParseExactlyFiveDemoRows() {
        CommonFileReq req = new CommonFileReq();
        req.setTemplateCode("stock_pool_import");
        CommonFileDto dto = service.downloadTemplate(req);
        MockMultipartFile file = new MockMultipartFile("file", dto.getFileName(),
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                Base64.getDecoder().decode(dto.getContentBase64()));
        List<Map<String, String>> rows = ExcelImportHelper.parseFirstSheet(file, 2000);
        assertEquals(5, rows.size());
        String[] codes = {"STOCK003.SH", "STOCK009.HK", "STOCK005.HK", "STOCK011.SZ", "STOCK013.SZ"};
        for (int index = 0; index < rows.size(); index++) {
            assertEquals(codes[index], rows.get(index).get("股票代码"));
            assertEquals(String.valueOf(index + 2), rows.get(index).get("__rowNo"));
            assertEquals(index == 1 ? "公司港股库" : "公司股票库", rows.get(index).get("父池名称"));
            assertEquals(index == 1 ? "港股基础库" : "基础库", rows.get(index).get("子池名称"));
            assertTrue(!rows.get(index).get("股票名称").isEmpty());
        }
    }

    @Test
    public void downloadTemplate_UnknownCode_Throws() {
        CommonFileReq req = new CommonFileReq();
        req.setTemplateCode("not_exists_tpl");
        try {
            service.downloadTemplate(req);
            fail();
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("未知模板编码"));
        }
    }

    /** 验证五类下载模板及说明页遵守统一样式，预留输入行保留代码文本格式。 */
    @Test
    public void downloadTemplatesShouldFollowExcelStyleGuidelines() throws Exception {
        String[] templateCodes = {"security_pool_import", "company_pool_import", "crmw_pool_import",
                "fund_pool_import", "stock_pool_import"};
        for (String templateCode : templateCodes) {
            CommonFileReq req = new CommonFileReq();
            req.setTemplateCode(templateCode);
            CommonFileDto dto = service.downloadTemplate(req);
            byte[] bytes = Base64.getDecoder().decode(dto.getContentBase64());
            try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                for (Sheet sheet : workbook) {
                    assertTrue(sheet.isDisplayGridlines());
                    assertEquals(0, sheet.getNumMergedRegions());
                    assertNull(sheet.getPaneInformation());
                    Row header = sheet.getRow(0);
                    int columnCount = 0;
                    while (columnCount < header.getLastCellNum() && header.getCell(columnCount) != null
                            && !header.getCell(columnCount).getStringCellValue().isEmpty()) {
                        columnCount++;
                    }
                    assertTrue(columnCount > 0);
                    int[] rowIndexes = {0, 1, sheet.getLastRowNum()};
                    for (int rowIndex : rowIndexes) {
                        Row row = sheet.getRow(rowIndex);
                        assertNotNull(row);
                        assertEquals(20.0F, row.getHeightInPoints(), 0.0F);
                        for (int column = 0; column < columnCount; column++) {
                            Cell cell = row.getCell(column);
                            assertNotNull(cell);
                            CellStyle style = cell.getCellStyle();
                            Font font = workbook.getFontAt(style.getFontIndex());
                            assertEquals("楷体", font.getFontName());
                            assertEquals(11, font.getFontHeightInPoints());
                            assertEquals(rowIndex == 0, font.getBold());
                            assertEquals(18 * 256, sheet.getColumnWidth(column));
                            assertEquals(VerticalAlignment.CENTER, style.getVerticalAlignment());
                            assertEquals(HorizontalAlignment.GENERAL, style.getAlignment());
                            assertTrue(!style.getWrapText());
                            assertEquals(BorderStyle.NONE, style.getBorderTop());
                            assertEquals(BorderStyle.NONE, style.getBorderBottom());
                            assertEquals(BorderStyle.NONE, style.getBorderLeft());
                            assertEquals(BorderStyle.NONE, style.getBorderRight());
                            if (rowIndex == 0) {
                                assertEquals(FillPatternType.SOLID_FOREGROUND, style.getFillPattern());
                                assertArrayEquals(new byte[] {(byte) 0x99, (byte) 0xCC, (byte) 0xFF},
                                        ((XSSFCellStyle) style).getFillForegroundXSSFColor().getRGB());
                            } else {
                                assertEquals(FillPatternType.NO_FILL, style.getFillPattern());
                                String name = header.getCell(column).getStringCellValue();
                                assertEquals(name.endsWith("代码") ? "@" : "General", style.getDataFormatString());
                            }
                        }
                    }
                }
            }
        }
    }
}
