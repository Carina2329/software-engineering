import { describe, expect, it } from 'vitest'
import {
  degradeNotice,
  formatCitationSection,
  formatCitationTitle,
} from '../src/views/common/components/ai/aiTypes'

describe('AI 引用与提示文案', () => {
  it('将旧英文知识库文件名转换成中文标题', () => {
    expect(formatCitationTitle('01-registration-rules'))
      .toBe('竞赛报名与审核规则')
    expect(formatCitationTitle('02-team-and-eligibility.md'))
      .toBe('队伍与参赛资格')
    expect(formatCitationTitle('03-work-and-review'))
      .toBe('作品材料与评审规则')
  })

  it('中文标题保持不变，未知技术文件名隐藏为平台规则', () => {
    expect(formatCitationTitle('竞赛报名与审核规则'))
      .toBe('竞赛报名与审核规则')
    expect(formatCitationTitle('internal-rule-v2')).toBe('平台规则')
    expect(formatCitationTitle(null)).toBe('平台规则')
  })

  it('清理章节路径中的 Markdown 和技术分隔符', () => {
    expect(formatCitationSection('## 报名时间')).toBe('报名时间')
    expect(formatCitationSection('报名规则 > 材料要求')).toBe('报名规则 / 材料要求')
    expect(formatCitationSection(null)).toBe('')
  })

  it('降级提示不再使用 AI 英文缩写', () => {
    expect(degradeNotice('MODEL_UNAVAILABLE'))
      .toBe('规则助手暂时无法解释，以下为你展示已核验的信息。')
  })
})
