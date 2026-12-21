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

/**
 * 评审成绩排名 Excel 生成服务（EP-121 导出的文件生成层）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：作品评审 → review 模块服务层（纯内存生成 xlsx，不访问数据库）。</li>
 *   <li>调用方：ReviewRankingServiceImpl.export() 在事务内调用 {@link #generate}。</li>
 *   <li>方法结构：
 *       <ul>
 *         <li>{@link #generate} —— 用 Apache POI 生成 xlsx 字节内容并组装导出文件；</li>
 *         <li>{@link #filename} —— 生成中文下载文件名（含届次名与“全部/前N”范围）；</li>
 *         <li>{@link #writeHeader}/{@link #writeNumeric}/{@link #writeText} —— 写表头与单元格的小工具；</li>
 *         <li>{@link #sanitizeFilenamePart} —— 清理届次名中的路径分隔符与控制字符。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>工作簿布局</b>：单 sheet“评审成绩排名”，第 0 行为表头（序号、学校、队伍名称、参赛成员、最终平均分），
 *       之后每行一个排名条目：序号与平均分为数字单元格（平均分格式 “0.00”），其余为文本单元格，
 *       参赛成员用中文顿号“、”连接。</li>
 *   <li><b>资源管理</b>：XSSFWorkbook 与 ByteArrayOutputStream 都用 try-with-resources 关闭；
 *       IO 异常统一包装为 IllegalStateException（属于系统错误，最终映射 500）。</li>
 *   <li><b>文件名规则</b>：{@code <届次名>-评审成绩排名-<全部|前N>.xlsx}；届次名为空时省略前缀。</li>
 *   <li><b>文件名安全</b>：sanitizeFilenamePart 去掉 “/”、“\\”、ISO 控制字符、Unicode 行/段分隔符
 *       （U+2028/U+2029），防止响应头注入或路径穿越；最终响应头还会再经 Controller 做 RFC 5987 编码。</li>
 *   <li><b>空集保护</b>：items 为空直接抛 IllegalStateException，避免导出空表（业务层在调用前已用
 *       completedCount == 0 返回 409，这里是兜底）。</li>
 * </ol>
 */
@Service
public class ReviewRankingExcelService {

    /** 工作表名称。 */
    private static final String SHEET_NAME = "评审成绩排名";
    /** 表头列名：序号、学校、队伍名称、参赛成员、最终平均分。 */
    private static final String[] HEADERS = {
            "序号", "学校", "队伍名称", "参赛成员", "最终平均分"
    };

    /**
     * 生成评审成绩排名 Excel 文件。
     *
     * @param editionName     届次名称（用于生成中文文件名）
     * @param normalizedTopN  规范化的 top_n（null 表示全部，用于文件名“全部/前N”）
     * @param items           排名条目（已按名次排好序）
     * @return 导出文件（文件名 + xlsx 字节内容）
     */
    public ReviewRankingExportFile generate(
            String editionName,
            Integer normalizedTopN,
            List<ReviewVos.ReviewRankingItemVO> items
    ) {
        // 兜底：没有可写内容时不允许生成空表
        if (items == null || items.isEmpty()) {
            throw new IllegalStateException("评审成绩排名导出内容不能为空");
        }

        // try-with-resources：确保工作簿与输出流在结束时关闭
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            // 创建唯一 sheet
            Sheet sheet = workbook.createSheet(SHEET_NAME);
            // 写第 0 行表头
            writeHeader(sheet);
            // 创建平均分数字格式样式：保留 2 位小数（0.00）
            XSSFCellStyle scoreStyle = workbook.createCellStyle();
            scoreStyle.setDataFormat(
                    workbook.getCreationHelper().createDataFormat().getFormat("0.00")
            );
            // 逐条写入排名行：行号从 1 开始（0 行是表头）
            for (int index = 0; index < items.size(); index++) {
                ReviewVos.ReviewRankingItemVO item = items.get(index);
                Row row = sheet.createRow(index + 1);
                // 列 0：名次（数字单元格）
                writeNumeric(row, 0, item.rankNo());
                // 列 1：学校名称（文本）
                writeText(row, 1, item.schoolName());
                // 列 2：队伍名称（文本）
                writeText(row, 2, item.teamName());
                // 列 3：参赛成员，用中文顿号连接（文本）
                writeText(row, 3, String.join("、", item.memberNames()));
                // 列 4：最终平均分（数字单元格 + 0.00 格式）
                Cell score = row.createCell(4, CellType.NUMERIC);
                score.setCellValue(new BigDecimal(item.averageScore()).doubleValue());
                score.setCellStyle(scoreStyle);
            }
            // 把工作簿写入内存输出流
            workbook.write(output);
            // 返回文件名 + 字节数组
            return new ReviewRankingExportFile(
                    filename(editionName, normalizedTopN),
                    output.toByteArray()
            );
        } catch (IOException exception) {
            // IO 异常按系统内部错误上抛（最终映射 500）
            throw new IllegalStateException("评审成绩排名 Excel 生成失败", exception);
        }
    }

    /**
     * 生成中文下载文件名：{@code <届次名>-评审成绩排名-<全部|前N>.xlsx}。
     *
     * @param editionName    届次名称
     * @param normalizedTopN 规范化 top_n；null 表示全部
     * @return 清理后的文件名
     */
    public String filename(String editionName, Integer normalizedTopN) {
        // 清理届次名中的非法字符
        String safeEditionName = sanitizeFilenamePart(editionName);
        // 届次名非空时加 "-" 前缀
        String prefix = safeEditionName.isEmpty() ? "" : safeEditionName + "-";
        // top_n 为 null 写“全部”，否则写“前N”
        String scope = normalizedTopN == null ? "全部" : "前" + normalizedTopN;
        // 拼接最终文件名
        return prefix + "评审成绩排名-" + scope + ".xlsx";
    }

    /** 写表头行：把 HEADERS 逐个写成文本单元格。 */
    private void writeHeader(Sheet sheet) {
        // 表头固定在第 0 行
        Row header = sheet.createRow(0);
        for (int index = 0; index < HEADERS.length; index++) {
            // 按列序号创建文本单元格并写入表头文字
            header.createCell(index, CellType.STRING).setCellValue(HEADERS[index]);
        }
    }

    /** 写数字单元格。 */
    private void writeNumeric(Row row, int column, int value) {
        // 创建数值类型单元格并赋值
        row.createCell(column, CellType.NUMERIC).setCellValue(value);
    }

    /** 写文本单元格（null 统一写空串，避免单元格为空）。 */
    private void writeText(Row row, int column, String value) {
        // 创建字符串类型单元格，null 转空串
        row.createCell(column, CellType.STRING).setCellValue(value == null ? "" : value);
    }

    /**
     * 清理文件名片段：去掉路径分隔符（/、\\）、ISO 控制字符以及 Unicode 行/段分隔符（U+2028/U+2029），
     * 最后去除首尾空白。输入为空/纯空白时返回空串。
     */
    private String sanitizeFilenamePart(String value) {
        // 空值或纯空白返回空串
        if (value == null || value.isBlank()) {
            return "";
        }
        StringBuilder sanitized = new StringBuilder();
        // 按码点遍历，先过滤危险字符再追加
        value.codePoints().forEach(codePoint -> {
            if (codePoint == '/' || codePoint == '\\'
                    || Character.isISOControl(codePoint)
                    || codePoint == '\u2028' || codePoint == '\u2029') {
                return; // 丢弃危险字符
            }
            sanitized.appendCodePoint(codePoint);
        });
        // 去掉首尾空白后返回
        return sanitized.toString().strip();
    }
}