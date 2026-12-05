# B → C 全文检索交接物

契约：`docs/business/business-core/search-contract-v1.md` 第 8.2 节
后端分支：`codex/search-backend-api`（基线 `feature/business-core@f07e11c`）

> 第 1–8 节为并行开发阶段的 **mock** 样例。
> **第 9 节是 2026-12-05 对真实 `contest_search_live`（6 篇文档）的联调结果，优先使用第 9 节。**
> 分页（`search_after`）已按方案二实现：后端当前页按 `contest_id` 聚合 + 前端跨页去重，见 9.5。

---

## 1. TypeScript 类型

```ts
export type SearchSuggestType = 'CONTEST' | 'EDITION';
export type EditionLevel = 'SCHOOL' | 'PROVINCE' | 'NATIONAL';

export interface SearchSuggestItem {
  type: SearchSuggestType;
  /** CONTEST 为 contest_id，EDITION 为 edition_id，均为字符串 */
  business_id: string;
  text: string;
  /** 仅 EDITION 返回，用于展示所属竞赛名称 */
  contest_name?: string;
}

export interface SearchSuggestData {
  items: SearchSuggestItem[];
}

export interface HighlightSegment {
  text: string;
  highlighted: boolean;
}

export interface SearchHighlights {
  contest_name: HighlightSegment[];
  edition_name: HighlightSegment[];
  intro: HighlightSegment[];
}

export interface MatchedEdition {
  edition_id: string;
  edition_name: string;
}

export interface SearchItem {
  contest_id: string;
  contest_name: string;
  edition_name: string;
  category: string | null;
  category_name: string | null;
  organizer: string | null;
  level: EditionLevel;
  status: string;
  /** 最多 10 条 */
  matched_editions: MatchedEdition[];
  highlights: SearchHighlights;
}

export interface SearchResultData {
  items: SearchItem[];
  /** 首页、中间页为 [_score, edition_id]；末页为 null */
  next_search_after: [number, string] | null;
}

export interface ApiResult<T> {
  code: number;
  message: string;
  data: T;
  trace_id: string;
}

export type SearchSuggestResponse = ApiResult<SearchSuggestData>;
export type SearchResponse = ApiResult<SearchResultData>;

/** 10001 参数校验失败（HTTP 400）；50000 依赖不可用（HTTP 500，可重试） */
export const SEARCH_ERROR_CODE = {
  INVALID_PARAM: 10001,
  INTERNAL_ERROR: 50000
} as const;
```

接口：

```text
GET /api/v1/search/contests/suggest?q=<关键词>&limit=<1-8>
GET /api/v1/search/contests?q=<关键词>&level=<SCHOOL|PROVINCE|NATIONAL>&category=<分类>&size=<1-50>&search_after=<score>&search_after=<edition_id>
```

未登录统一 HTTP 401 + `30001`。

---

## 2. 成功样例（EP-109）

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "type": "CONTEST", "business_id": "1001", "text": "全国大学生数学建模竞赛" },
      {
        "type": "EDITION",
        "business_id": "2001",
        "text": "2026 年全国大学生数学建模竞赛",
        "contest_name": "全国大学生数学建模竞赛"
      }
    ]
  },
  "trace_id": "6f1c2a9e8b7d4c3a9f0e1d2c3b4a5f60"
}
```

## 3. 成功样例（EP-110）

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "contest_id": "1001",
        "contest_name": "全国大学生数学建模竞赛",
        "edition_name": "2026 年全国大学生数学建模竞赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "中国工业与应用数学学会",
        "level": "NATIONAL",
        "status": "REGISTERING",
        "matched_editions": [
          { "edition_id": "2001", "edition_name": "2026 年全国大学生数学建模竞赛" },
          { "edition_id": "2000", "edition_name": "2025 年全国大学生数学建模竞赛" }
        ],
        "highlights": {
          "contest_name": [
            { "text": "全国大学生", "highlighted": false },
            { "text": "数学建模", "highlighted": true },
            { "text": "竞赛", "highlighted": false }
          ],
          "edition_name": [],
          "intro": []
        }
      }
    ],
    "next_search_after": [12.34, "2001"]
  },
  "trace_id": "9a8b7c6d5e4f3a2b1c0d9e8f7a6b5c4d"
}
```

## 4. 空结果

```json
{
  "code": 0,
  "message": "success",
  "data": { "items": [], "next_search_after": null },
  "trace_id": "8b9c0d1e2f3a4b5c6d7e8f9012345678"
}
```

## 5. 参数错误 HTTP 400 + 10001

场景：`q` 少于 2 个字符、`limit` 不在 1-8、`size` 不在 1-50、`search_after` 不是两个值或分数非法。

```json
{
  "code": 10001,
  "message": "关键词至少需要 2 个字符",
  "data": null,
  "trace_id": "9c0d1e2f3a4b5c6d7e8f90123456789a"
}
```

## 6. 依赖故障 HTTP 500 + 50000

场景：Elasticsearch 不可用或查询超时，前端可重试。

```json
{
  "code": 50000,
  "message": "系统内部错误",
  "data": null,
  "trace_id": "0d1e2f3a4b5c6d7e8f90123456789abc"
}
```

---

## 7. 权限 mock 之一：PUBLIC + SCHOOL + PROVINCE

普通学生已关联学校与省份，三类均可见；不可见项不会出现。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "contest_id": "1001",
        "contest_name": "全国大学生数学建模竞赛",
        "edition_name": "2026 年全国大学生数学建模竞赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "中国工业与应用数学学会",
        "level": "NATIONAL",
        "status": "REGISTERING",
        "matched_editions": [
          { "edition_id": "2001", "edition_name": "2026 年全国大学生数学建模竞赛" }
        ],
        "highlights": { "contest_name": [], "edition_name": [], "intro": [] }
      },
      {
        "contest_id": "1002",
        "contest_name": "阳光学院数学建模校赛",
        "edition_name": "2026 年阳光学院数学建模校赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "阳光学院",
        "level": "SCHOOL",
        "status": "REGISTERING",
        "matched_editions": [
          { "edition_id": "2002", "edition_name": "2026 年阳光学院数学建模校赛" }
        ],
        "highlights": { "contest_name": [], "edition_name": [], "intro": [] }
      },
      {
        "contest_id": "1003",
        "contest_name": "四川省大学生数学建模竞赛",
        "edition_name": "2026 年四川省大学生数学建模竞赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "四川省教育厅",
        "level": "PROVINCE",
        "status": "REGISTERING",
        "matched_editions": [
          { "edition_id": "2003", "edition_name": "2026 年四川省大学生数学建模竞赛" }
        ],
        "highlights": { "contest_name": [], "edition_name": [], "intro": [] }
      }
    ],
    "next_search_after": null
  },
  "trace_id": "1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d"
}
```

## 8. 权限 mock 之二：仅授权 UNLISTED

学生无学校/省份或不满足范围，只有被授权的 UNLISTED 届次可见。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "contest_id": "1010",
        "contest_name": "人工智能算法挑战赛",
        "edition_name": "2026 年人工智能算法挑战赛（邀请赛）",
        "category": "ARTIFICIAL_INTELLIGENCE",
        "category_name": "人工智能类",
        "organizer": "中国计算机学会",
        "level": "NATIONAL",
        "status": "REGISTERING",
        "matched_editions": [
          { "edition_id": "2010", "edition_name": "2026 年人工智能算法挑战赛（邀请赛）" }
        ],
        "highlights": { "contest_name": [], "edition_name": [], "intro": [] }
      }
    ],
    "next_search_after": null
  },
  "trace_id": "2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d7e"
}
```

---

## 9. 去重 mock 之一：同一竞赛多字段命中

同一 CONTEST 在竞赛名称、分类、简介多处命中，只返回一条 CONTEST。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "type": "CONTEST", "business_id": "1001", "text": "全国大学生数学建模竞赛" },
      {
        "type": "EDITION",
        "business_id": "2001",
        "text": "2026 年全国大学生数学建模竞赛",
        "contest_name": "全国大学生数学建模竞赛"
      }
    ]
  },
  "trace_id": "3c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f"
}
```

## 10. 去重 mock 之二：不同竞赛同名届次

两个竞赛下都存在“2026 年数学建模竞赛”，必须各自保留，用 `contest_name` 区分。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "type": "EDITION",
        "business_id": "2001",
        "text": "2026 年数学建模竞赛",
        "contest_name": "全国大学生数学建模竞赛"
      },
      {
        "type": "EDITION",
        "business_id": "2101",
        "text": "2026 年数学建模竞赛",
        "contest_name": "华东地区数学建模邀请赛"
      }
    ]
  },
  "trace_id": "4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f90"
}
```

---

## 11. 游标样例：首页

请求：`GET /api/v1/search/contests?q=建模&size=2`

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "contest_id": "1001", "contest_name": "全国大学生数学建模竞赛", "edition_name": "2026 年全国大学生数学建模竞赛", "category": "MATH_MODELING", "category_name": "数学建模类", "organizer": "中国工业与应用数学学会", "level": "NATIONAL", "status": "REGISTERING", "matched_editions": [{ "edition_id": "2001", "edition_name": "2026 年全国大学生数学建模竞赛" }], "highlights": { "contest_name": [], "edition_name": [], "intro": [] } },
      { "contest_id": "1002", "contest_name": "阳光学院数学建模校赛", "edition_name": "2026 年阳光学院数学建模校赛", "category": "MATH_MODELING", "category_name": "数学建模类", "organizer": "阳光学院", "level": "SCHOOL", "status": "REGISTERING", "matched_editions": [{ "edition_id": "2002", "edition_name": "2026 年阳光学院数学建模校赛" }], "highlights": { "contest_name": [], "edition_name": [], "intro": [] } }
    ],
    "next_search_after": [12.34, "2002"]
  },
  "trace_id": "5e6f7a8b9c0d1e2f3a4b5c6d7e8f9012"
}
```

## 12. 游标样例：中间页

请求：`GET /api/v1/search/contests?q=建模&size=2&search_after=12.34&search_after=2002`

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "contest_id": "1003", "contest_name": "四川省大学生数学建模竞赛", "edition_name": "2026 年四川省大学生数学建模竞赛", "category": "MATH_MODELING", "category_name": "数学建模类", "organizer": "四川省教育厅", "level": "PROVINCE", "status": "REGISTERING", "matched_editions": [{ "edition_id": "2003", "edition_name": "2026 年四川省大学生数学建模竞赛" }], "highlights": { "contest_name": [], "edition_name": [], "intro": [] } },
      { "contest_id": "1004", "contest_name": "华东地区数学建模邀请赛", "edition_name": "2026 年华东地区数学建模邀请赛", "category": "MATH_MODELING", "category_name": "数学建模类", "organizer": "华东地区竞赛联盟", "level": "PROVINCE", "status": "REGISTERING", "matched_editions": [{ "edition_id": "2004", "edition_name": "2026 年华东地区数学建模邀请赛" }], "highlights": { "contest_name": [], "edition_name": [], "intro": [] } }
    ],
    "next_search_after": [6.78, "2004"]
  },
  "trace_id": "6f7a8b9c0d1e2f3a4b5c6d7e8f901234"
}
```

## 13. 游标样例：末页

请求：`GET /api/v1/search/contests?q=建模&size=2&search_after=6.78&search_after=2004`

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "contest_id": "1005", "contest_name": "研究生数学建模竞赛", "edition_name": "2026 年研究生数学建模竞赛", "category": "MATH_MODELING", "category_name": "数学建模类", "organizer": "中国学位与研究生教育学会", "level": "NATIONAL", "status": "REGISTERING", "matched_editions": [{ "edition_id": "2005", "edition_name": "2026 年研究生数学建模竞赛" }], "highlights": { "contest_name": [], "edition_name": [], "intro": [] } }
    ],
    "next_search_after": null
  },
  "trace_id": "7a8b9c0d1e2f3a4b5c6d7e8f90123456"
}
```

---

## 14. 前端必须遵守的约束

1. `q` 少于 2 个字符不请求，提示“至少输入 2 个字符”。
2. 联想 300ms 防抖，取消旧请求并丢弃乱序响应。
3. 联想项点击后把 `text` 回填并执行 EP-110，不直接跳详情。
4. EDITION 联想必须显示 `contest_name`；不同竞赛同名届次是两条。
5. 高亮按 `highlighted` 渲染纯文本 + `<mark>`，禁止 `v-html`。
6. 加载更多原样回传 `next_search_after`；为 `null` 才是末页。跨页必须维护
   `seenContestIds` 去重，某页无新增卡片但游标非空时继续请求下一页。
7. 关键词和筛选写入 URL，刷新可恢复。
8. 无关键词时保留原有竞赛浏览、推荐区和传统分页。

---

## 9. 真实联调结果（2026-12-05）

环境：ES `http://127.0.0.1:9200`，别名 `contest_search_live`，物理索引
`contest_search_v1_20261205035714737_8e178cc2`，6 篇文档；MySQL 隔离库
`contest_search_it_20261204`；Redis 127.0.0.1:6379。
执行方式：`RUN_SEARCH_IT=true` 的真实 HTTP + 真实 ES 测试，结果 5 通过、0 跳过。
测试上下文已强制 `storage.type=local`，**不需要启动 SeaweedFS**；联调仅依赖 MySQL、Redis、ES 三项。

### 9.1 索引内真实文档（edition_id → 权限）

| edition_id | contest_id | 届次 | status | visibility | school_id | province_code | owner_org_id |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 1 | 2026年A大学统计建模校赛 | REGISTERING | SCHOOL | 2 | - | 2 |
| 2 | 1 | 2026年B大学统计建模校赛 | SUBMITTING | SCHOOL | 3 | - | 3 |
| 3 | 1 | 2026年四川省统计建模省赛 | REVIEWING | PROVINCE | - | 510000 | 6 |
| 4 | 1 | 2026年全国统计建模决赛 | PUBLISHING | PUBLIC | - | - | 7 |
| 5 | 2 | 2026年四川省软件设计赛 | ARCHIVED | UNLISTED | - | 510000 | 6（event 授权给 reviewer） |
| 6 | 2 | 2026年四川省软件设计赛-权限草稿 | DRAFT | DRAFT | - | 510000 | 6 |

`contest_search_live` 中 “数学建模” 命中 4 篇（1–4），“软件设计” 命中 2 篇（5、6），与前置说明一致。

### 9.2 EP-109 真实响应

`GET /api/v1/search/contests/suggest?q=全国&limit=8`（student_a）：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "type": "CONTEST", "text": "全国大学生统计建模大赛", "business_id": "1" },
      { "type": "EDITION", "text": "2026年A大学统计建模校赛", "business_id": "1", "contest_name": "全国大学生统计建模大赛" },
      { "type": "EDITION", "text": "2026年四川省统计建模省赛", "business_id": "3", "contest_name": "全国大学生统计建模大赛" },
      { "type": "EDITION", "text": "2026年全国统计建模决赛", "business_id": "4", "contest_name": "全国大学生统计建模大赛" }
    ]
  }
}
```

student_a 实际可见 edition：1、3、4；**不含** 2（B 校）、5（UNLISTED）、6（DRAFT）。

`GET /api/v1/search/contests/suggest?q=四川&limit=8`（search_reviewer）：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      { "type": "CONTEST", "text": "四川省软件设计大赛", "business_id": "2" },
      { "type": "EDITION", "text": "2026年四川省软件设计赛", "business_id": "5", "contest_name": "四川省软件设计大赛" }
    ]
  }
}
```

reviewer 可见 5（已授权 UNLISTED），**不含** 6（DRAFT）。

真实行为说明：EP-109 已改为“completion 优先 + 安全 fallback”。completion 按名称开头
匹配（`q=全国`、`q=四川` 命中）；当过滤后不足 `limit` 时，后端用同一个安全过滤器
对 `contest_name`、`edition_name`、`category_name` 做普通全文召回，结果排在
completion 之后，按 `type + business_id` 去重。因此 `q=数学建模`、`q=软件设计`
现在也能返回本账号权限内的联想项。

### 9.3 EP-110 真实响应（student_a）

`GET /api/v1/search/contests?q=数学建模&size=20`：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "contest_id": "1",
        "contest_name": "全国大学生统计建模大赛",
        "edition_name": "2026年A大学统计建模校赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "全国赛事组委会",
        "level": "SCHOOL",
        "status": "REGISTERING",
        "matched_editions": [
          { "edition_id": "1", "edition_name": "2026年A大学统计建模校赛" },
          { "edition_id": "3", "edition_name": "2026年四川省统计建模省赛" },
          { "edition_id": "4", "edition_name": "2026年全国统计建模决赛" }
        ],
        "highlights": {
          "contest_name": [
            { "text": "全国大学生统计", "highlighted": false },
            { "text": "建模", "highlighted": true },
            { "text": "大赛", "highlighted": false }
          ],
          "edition_name": [
            { "text": "2026年A大学统计", "highlighted": false },
            { "text": "建模", "highlighted": true },
            { "text": "校赛", "highlighted": false }
          ],
          "intro": [
            { "text": "统计", "highlighted": false },
            { "text": "建模", "highlighted": true },
            { "text": "校赛、省赛和全国赛演示系列", "highlighted": false }
          ]
        }
      }
    ],
    "next_search_after": null
  }
}
```

### 9.4 真实权限矩阵

| 账号 | q=数学建模 可见 edition | 说明 |
| --- | --- | --- |
| student_a | 1、3、4 | 本校 SCHOOL + 四川 PROVINCE + PUBLIC |
| student_b | 2、3、4 | 不含 A 校 1 |
| search_reviewer | 无（数学建模无授权） | `q=软件设计` 时可见 5，不含 6 |
| school_admin_a | 1 | ORGANIZATION 范围 |
| province_admin_sc | 1（代表性届次 3） | PROVINCE 范围 |
| national_admin | 1（代表性届次 4） | NATIONAL-ORG 范围 |

- 所有普通账号均看不到 DRAFT(6)；后端当前页按 `contest_id` 聚合后一个竞赛一张卡
  （前端跨页再去重，见 9.5）；`matched_editions` ≤ 10；高亮为结构化片段，无 HTML。
- EP-109 与 EP-110 使用同一安全过滤器：student_a 联想 edition 集合 = 正式搜索
  `matched_editions` 集合 = {1,3,4}；reviewer 为 {5}。

### 9.5 分页：已按方案二实现（取消 collapse）

后端不再使用 collapse：固定排序仍为 `_score DESC, edition_id ASC`，`search_after`
仍为 `[number, string]`，后端只对**当前页**按 `contest_id` 聚合去重，
`next_search_after` 由原始 `size+1` 判断。真实翻页结果：`size=1` 时依次返回
contest 1、contest 1（其他届次）、…、contest 2，最后一页 `next_search_after=null`。

前端必须遵守：

1. 维护跨所有已加载页面的 `seenContestIds`，不能只对当前页去重；
2. 已出现过的 `contest_id` 后续页不再展示；
3. 某页去重后没有新增卡片但 `next_search_after !== null`，继续请求下一页；
4. 只有 `next_search_after === null` 才是末页。

真实联调中 `size=1` 的页面序列与跨页去重后集合为 `[1, 2]`，末页 items 非空、
`next_search_after` 为 `null`。

### 9.6 真实错误响应

| 场景 | 实际结果 |
| --- | --- |
| `q=数` | `400`，`{"code":10001,"message":"关键词至少需要 2 个字符"}` |
| `search_after=abc&search_after=1` | `400`，`{"code":10001,"message":"search_after 结构非法"}` |
| 未登录 | `401`，`{"code":30001,"message":"未登录或令牌缺失"}` |
| ES 不可用 | `500` + `50000`（单测覆盖；联调未停容器） |

### 9.7 与 A 字段契约的差异

- 索引字段名、类型、`suggest.input`、`_id=edition_id` 均与契约一致，B 无需改字段。
- `suggest` 使用 `contest_ik_max_word`，completion 只按输入串开头匹配；中间词由 B 的
  安全 fallback 补足，未修改索引与映射。
- 契约中的 `collapse=contest_id` 已按组长确认改为“后端当前页聚合 + 前端跨页去重”。
