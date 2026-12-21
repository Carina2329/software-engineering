/**
 * 大屏时间展示工具：把后端返回的时间字符串统一按 `Asia/Shanghai` 格式化。
 *
 * 模块内复用同一个 `Intl.DateTimeFormat` 实例，避免每次渲染重复构造格式化器。
 * 仅负责展示层转换，不修改原始数据；非法或缺失值采用降级返回而非抛错。
 */

/** 共享的上海时区格式化器，固定输出年月日时分秒（24 小时制）。 */
const SHANGHAI_TIME_FORMATTER = new Intl.DateTimeFormat('zh-CN', {
  // 固定按上海时区输出，不随用户浏览器本地时区变化。
  timeZone: 'Asia/Shanghai',
  // 年份输出完整四位数字。
  year: 'numeric',
  // 月份固定两位，不足补零。
  month: '2-digit',
  // 日期固定两位，不足补零。
  day: '2-digit',
  // 小时固定两位，采用 24 小时制。
  hour: '2-digit',
  // 分钟固定两位。
  minute: '2-digit',
  // 秒固定两位。
  second: '2-digit',
  // 关闭 12 小时制，避免出现上午/下午。
  hour12: false,
})

/**
 * 将时间值格式化为上海时区的 `YYYY-MM-DD HH:mm:ss` 展示文本。
 *
 * 降级语义：
 * - 传入 `null`、`undefined` 或空字符串时返回占位符 `—`；
 * - 传入无法被 `Date` 解析的字符串时原样返回该字符串，不抛异常；
 * - 正常日期使用共享格式化器输出，并把 `zh-CN` 默认的 `/` 分隔符替换为 `-`。
 *
 * @param value 后端返回的时间字符串（通常为 ISO 8601）或空值
 * @returns 可直接展示的上海时区时间文本、占位符 `—` 或原始非法字符串
 */
export function formatShanghaiTime(value: string | null | undefined): string {
  // null、undefined 或空字符串都视为无时间可展示。
  if (!value) {
    // 返回统一占位符，页面可直接展示而不出现空白。
    return '—'
  }

  // 把后端返回的时间字符串解析为 Date 对象。
  const time = new Date(value)
  // Date 解析失败时 getTime() 会返回 NaN。
  if (Number.isNaN(time.getTime())) {
    // 非法时间原样返回，便于排查问题且不让页面抛异常。
    return value
  }

  // 用共享格式化器输出文本，并把 zh-CN 默认的 `/` 分隔符统一替换成 `-`。
  return SHANGHAI_TIME_FORMATTER.format(time).replace(/\//g, '-')
}
