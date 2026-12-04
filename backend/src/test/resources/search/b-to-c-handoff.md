# B → C 全文检索交接物

契约：`docs/business/business-core/search-contract-v1.md` 第 8.2 节
后端分支：`codex/search-backend-api`（基线 `feature/business-core@c132f28`）

> 本文所有响应均为 **mock**，用于并行开发与联调前自测，不代表真实 ES 结论。
> 真实 ES 联调、IK 分词、suggest 与 collapse 的实际行为以组员 A 完成全量导入后的真实响应为准。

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
6. 加载更多原样回传 `next_search_after`，为 `null` 时禁用。
7. 关键词和筛选写入 URL，刷新可恢复。
8. 无关键词时保留原有竞赛浏览、推荐区和传统分页。
