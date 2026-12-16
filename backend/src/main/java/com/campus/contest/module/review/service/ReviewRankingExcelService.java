package com.campus.contest.module.review.service;

import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.vo.ReviewVos;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

@Service
public class ReviewRankingExcelService {

    private static final String SHEET_NAME = "评审成绩排名";
    private static final String[] HEADERS = {
            "序号", "学校", "队伍名称", "参赛成员", "最终平均分"
    };

    public ReviewRankingExportFile generate(
            String editionName,
            Integer normalizedTopN,
            List<ReviewVos.ReviewRankingItemVO> items
    ) {
        if (items == null || items.isEmpty()) {
            throw new IllegalStateException("评审成绩排名导出内容不能为空");
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(SHEET_NAME);
            writeHeader(sheet);
            XSSFCellStyle scoreStyle = workbook.createCellStyle();
            scoreStyle.setDataFormat(
                    workbook.getCreationHelper().createDataFormat().getFormat("0.00")
            );
            for (int index = 0; index < items.size(); index++) {
                ReviewVos.ReviewRankingItemVO item = items.get(index);
                Row row = sheet.createRow(index + 1);
                writeNumeric(row, 0, item.rankNo());
                writeText(row, 1, item.schoolName());
                writeText(row, 2, item.teamName());
                writeText(row, 3, String.join("、", item.memberNames()));
                Cell score = row.createCell(4, CellType.NUMERIC);
                score.setCellValue(new BigDecimal(item.averageScore()).doubleValue());
                score.setCellStyle(scoreStyle);
            }
            workbook.write(output);
            return new ReviewRankingExportFile(
                    filename(editionName, normalizedTopN),
                    output.toByteArray()
            );
        } catch (IOException exception) {
            throw new IllegalStateException("评审成绩排名 Excel 生成失败", exception);
        }
    }

    public String filename(String editionName, Integer normalizedTopN) {
        String safeEditionName = sanitizeFilenamePart(editionName);
        String prefix = safeEditionName.isEmpty() ? "" : safeEditionName + "-";
        String scope = normalizedTopN == null ? "全部" : "前" + normalizedTopN;
        return prefix + "评审成绩排名-" + scope + ".xlsx";
    }

    private void writeHeader(Sheet sheet) {
        Row header = sheet.createRow(0);
        for (int index = 0; index < HEADERS.length; index++) {
            header.createCell(index, CellType.STRING).setCellValue(HEADERS[index]);
        }
    }

    private void writeNumeric(Row row, int column, int value) {
        row.createCell(column, CellType.NUMERIC).setCellValue(value);
    }

    private void writeText(Row row, int column, String value) {
        row.createCell(column, CellType.STRING).setCellValue(value == null ? "" : value);
    }

    private String sanitizeFilenamePart(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        StringBuilder sanitized = new StringBuilder();
        value.codePoints().forEach(codePoint -> {
            if (codePoint == '/' || codePoint == '\\'
                    || Character.isISOControl(codePoint)
                    || codePoint == '\u2028' || codePoint == '\u2029') {
                return;
            }
            sanitized.appendCodePoint(codePoint);
        });
        return sanitized.toString().strip();
    }
}
