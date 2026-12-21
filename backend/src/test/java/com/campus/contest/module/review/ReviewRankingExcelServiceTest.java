package com.campus.contest.module.review;

import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingExcelService;
import com.campus.contest.module.review.vo.ReviewVos;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewRankingExcelServiceTest {

    private final ReviewRankingExcelService service = new ReviewRankingExcelService();

    @Test
    @DisplayName("Excel 固定单工作表五列，文本拒绝公式，均分为 0.00 数值格式")
    void generatesFixedWorkbookAndDoesNotCreateFormulaCells() throws Exception {
        List<ReviewVos.ReviewRankingItemVO> items = List.of(
                new ReviewVos.ReviewRankingItemVO(
                        1,
                        "9",
                        "=1+1",
                        "+队伍",
                        List.of("-张三", "@李四"),
                        "86.50"
                )
        );

        ReviewRankingExportFile file = service.generate("2026年四川省统计建模省赛", 20, items);

        assertThat(file.filename()).isEqualTo(
                "2026年四川省统计建模省赛-评审成绩排名-前20.xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook(
                new ByteArrayInputStream(file.content()))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getRow(0).getLastCellNum()).isEqualTo((short) 5);
            assertThat(cells(sheet.getRow(0))).containsExactly(
                    "序号", "学校", "队伍名称", "参赛成员", "最终平均分");

            Row row = sheet.getRow(1);
            assertThat(row.getCell(0).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(row.getCell(0).getNumericCellValue()).isEqualTo(1.0);
            assertPlainText(row.getCell(1), "=1+1");
            assertPlainText(row.getCell(2), "+队伍");
            assertPlainText(row.getCell(3), "-张三、@李四");

            Cell score = row.getCell(4);
            assertThat(score.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(score.getNumericCellValue()).isEqualTo(86.50);
            assertThat(score.getCellStyle().getDataFormatString()).isEqualTo("0.00");
        }
    }

    @Test
    @DisplayName("Excel 参赛成员使用中文顿号且不显示队长标记")
    void joinsMembersWithoutLeaderMarker() throws Exception {
        ReviewRankingExportFile file = service.generate("测试届次", null, List.of(
                new ReviewVos.ReviewRankingItemVO(
                        1,
                        "10",
                        "四川演示学校",
                        "1队",
                        List.of("张三", "李四", "王五"),
                        "90.00"
                )
        ));

        try (XSSFWorkbook workbook = new XSSFWorkbook(
                new ByteArrayInputStream(file.content()))) {
            String members = workbook.getSheetAt(0).getRow(1).getCell(3).getStringCellValue();
            assertThat(members).isEqualTo("张三、李四、王五");
            assertThat(members).doesNotContain("队长");
            assertThat(file.filename()).isEqualTo("测试届次-评审成绩排名-全部.xlsx");
        }
    }

    @Test
    @DisplayName("下载文件名过滤路径分隔符、换行和控制字符")
    void sanitizesFilename() {
        String filename = service.filename(
                "2026/四川\\省赛\r\n\u0001\u2028A", 20);

        assertThat(filename).isEqualTo("2026四川省赛A-评审成绩排名-前20.xlsx");
        assertThat(filename).doesNotContain("/", "\\", "\r", "\n", "\u0001", "\u2028");
    }

    private void assertPlainText(Cell cell, String expected) {
        assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
        assertThat(cell.getStringCellValue()).isEqualTo(expected);
    }

    private List<String> cells(Row row) {
        return List.of(
                row.getCell(0).getStringCellValue(),
                row.getCell(1).getStringCellValue(),
                row.getCell(2).getStringCellValue(),
                row.getCell(3).getStringCellValue(),
                row.getCell(4).getStringCellValue()
        );
    }
}
