import { beforeEach, describe, expect, it, vi } from "vitest"

const mockFiles = new Map<string, string>()
const mockDirs = new Set<string>()
const mockBase64 = new Map<string, { base64: string; mimeType: string }>()

vi.mock("@/commands/fs", () => ({
  fileExists: vi.fn(async (p: string) => {
    const norm = p.replace(/\\/g, "/")
    return mockFiles.has(norm) || mockDirs.has(norm)
  }),
  createDirectory: vi.fn(async (p: string) => {
    mockDirs.add(p.replace(/\\/g, "/"))
  }),
  readFile: vi.fn(async (p: string) => {
    const norm = p.replace(/\\/g, "/")
    const val = mockFiles.get(norm)
    if (val === undefined) throw new Error(`ENOENT: ${norm}`)
    return val
  }),
  writeFile: vi.fn(async (p: string, contents: string) => {
    mockFiles.set(p.replace(/\\/g, "/"), contents)
  }),
  listDirectory: vi.fn(async (dir: string) => {
    const normDir = dir.replace(/\\/g, "/").replace(/\/+$/, "")
    const buildTree = (baseDir: string, depthLeft: number): Array<{
      name: string
      path: string
      is_dir: boolean
      children?: unknown[]
    }> => {
      const seenDirs = new Set<string>()
      const out: Array<{ name: string; path: string; is_dir: boolean; children?: unknown[] }> = []
      for (const key of mockFiles.keys()) {
        if (key.startsWith(`${baseDir}/`)) {
          const rest = key.slice(baseDir.length + 1)
          const slashIdx = rest.indexOf("/")
          if (slashIdx < 0) {
            out.push({ name: rest, path: key, is_dir: false })
          } else {
            seenDirs.add(rest.slice(0, slashIdx))
          }
        }
      }
      for (const d of mockDirs) {
        if (d.startsWith(`${baseDir}/`)) {
          const rest = d.slice(baseDir.length + 1)
          const seg = rest.split("/")[0]
          if (seg) seenDirs.add(seg)
        }
      }
      for (const dirName of seenDirs) {
        const childPath = `${baseDir}/${dirName}`
        out.push({
          name: dirName,
          path: childPath,
          is_dir: true,
          children: depthLeft > 1 ? buildTree(childPath, depthLeft - 1) : [],
        })
      }
      return out
    }
    return buildTree(normDir, 3)
  }),
  readFileAsBase64: vi.fn(async (p: string) => {
    const norm = p.replace(/\\/g, "/")
    return mockBase64.get(norm) ?? { base64: "/9j/4AAQSkZJRg==", mimeType: "image/jpeg" }
  }),
}))

const captionImageMock = vi.fn()
vi.mock("@/lib/vision-caption", () => ({
  captionImage: (...args: unknown[]) => captionImageMock(...args),
}))

const streamChatMock = vi.fn()
vi.mock("@/lib/llm-client", () => ({
  streamChat: (...args: unknown[]) => streamChatMock(...args),
}))

vi.mock("@/lib/project-file-tree-refresh", () => ({
  refreshProjectFileTree: vi.fn(async () => {}),
}))

import {
  classifyVisionCaption,
  extractActionItemsFromVisionDiaryMarkdown,
  extractVisionDayFromSubdir,
  findSyncedVisionDiaryMdForDay,
  parseVisionPhotoTimeLabel,
  runVisionDailyDigest,
} from "./vision-daily-digest"
import { isAllowedPersonalSourcePath, refreshTodosFromKnowledgeBase } from "./kb-today-todos"

const TEST_LLM = {
  provider: "openai" as const,
  apiKey: "test-key",
  baseUrl: "https://api.example.com/v1",
  model: "gpt-4o-mini",
  ollamaUrl: "",
  customEndpoint: "",
  maxContextSize: 128000,
  ingestReasoningEffort: "none" as const,
  chatReasoningEffort: "none" as const,
}

describe("vision-daily-digest", () => {
  beforeEach(() => {
    mockFiles.clear()
    mockDirs.clear()
    mockBase64.clear()
    captionImageMock.mockReset()
    streamChatMock.mockReset()
  })

  it("parses photo timestamps and vision subdirs cleanly", () => {
    expect(parseVisionPhotoTimeLabel("cam_20261216_143012_000042.jpg")).toBe("14:30")
    expect(parseVisionPhotoTimeLabel("cam_unsynced_000001.jpg")).toBe("未校时")
    expect(extractVisionDayFromSubdir("vision/2026-12-16")).toBe("2026-12-16")
    expect(extractVisionDayFromSubdir("vision/2026-12-16/")).toBe("2026-12-16")
    expect(extractVisionDayFromSubdir("社交信息/随身相机/2026-12/2026-12-18")).toBe("2026-12-18")
    expect(extractVisionDayFromSubdir("随身相机/2026-12/2026-12-18/")).toBe("2026-12-18")
    expect(extractVisionDayFromSubdir("日迹日报/2026")).toBeNull()
  })

  it("classifies junk captions vs valid visual captures", () => {
    expect(classifyVisionCaption("[JUNK] 镜头被衣物遮挡纯黑")).toEqual({
      isJunk: true,
      cleanCaption: "镜头被衣物遮挡纯黑",
    })
    expect(classifyVisionCaption("会议室白板上写着：周五前完成接口联调")).toEqual({
      isJunk: false,
      cleanCaption: "会议室白板上写着：周五前完成接口联调",
    })
  })

  it("captions incrementally, filters junk, writes daily markdown, and deduplicates suggestions", async () => {
    const projectPath = "D:/Vault"
    const day = "2026-12-16"
    mockDirs.add(`${projectPath}/raw/sources/vision/${day}`)
    mockFiles.set(`${projectPath}/raw/sources/vision/${day}/cam_20261216_093000_000001.jpg`, "bin1")
    mockFiles.set(`${projectPath}/raw/sources/vision/${day}/cam_20261216_093500_000002.jpg`, "bin2")

    // Pre-existing todo so near-duplicate action item gets filtered out
    mockFiles.set(
      `${projectPath}/.llm-wiki/today-todos.json`,
      JSON.stringify([
        {
          id: "t-1",
          title: "完成接口联调",
          status: "in_progress",
          deleted: false,
          createdAt: 1,
          updatedAt: 1,
        },
      ]),
    )

    captionImageMock
      .mockResolvedValueOnce("[JUNK] 严重模糊的地板画面")
      .mockResolvedValueOnce("会议室白板写着：1. 完成接口联调；2. 购买 M5Stack 备用磁铁")

    streamChatMock.mockImplementation(
      async (_cfg: unknown, _msgs: unknown, cb: { onToken: (s: string) => void; onDone: () => void }) => {
        cb.onToken(
          JSON.stringify({
            overview: "上午参加产品评审，在白板记录了两项待办。",
            clusters: [
              {
                timeRange: "09:35",
                scene: "会议室白板讨论",
                summary: "白板列出了接口联调与硬件配件采购两项任务。",
                extractedText: ["完成接口联调", "购买 M5Stack 备用磁铁"],
                photos: ["cam_20261216_093500_000002.jpg"],
              },
            ],
            highlights: ["白板记录了本周接口联调计划"],
            actionItems: [
              { title: "完成接口联调", reason: "白板任务1", bucket: "today" },
              { title: "购买 M5Stack 备用磁铁", reason: "白板任务2", bucket: "later" },
            ],
          }),
        )
        cb.onDone()
      },
    )

    const res1 = await runVisionDailyDigest(projectPath, { day, llmConfig: TEST_LLM })
    expect(res1.photoCount).toBe(2)
    expect(res1.newlyCaptioned).toBe(2)
    expect(res1.validCount).toBe(1)
    expect(res1.junkCount).toBe(1)
    expect(res1.suggestionsAdded).toBe(1) // "完成接口联调" deduplicated against existing todo
    expect(res1.digestRelPath).toBe(`raw/sources/vision/${day}/线下视觉摘要.md`)

    const md = mockFiles.get(`${projectPath}/raw/sources/vision/${day}/线下视觉摘要.md`) ?? ""
    expect(md).toContain('type: "vision-daily"')
    expect(md).toContain("会议室白板讨论")
    expect(md).toContain("购买 M5Stack 备用磁铁")

    const suggestionsRaw = mockFiles.get(`${projectPath}/.llm-wiki/todo-suggestions.json`) ?? "[]"
    const suggestions = JSON.parse(suggestionsRaw) as Array<{ title: string; sourceLabel?: string }>
    expect(suggestions).toHaveLength(1)
    expect(suggestions[0].title).toBe("购买 M5Stack 备用磁铁")
    expect(suggestions[0].sourceLabel).toBe(`随身相机 ${day}`)

    // Second run with no new photos must reuse cached captions (0 new vision calls!)
    captionImageMock.mockClear()
    const res2 = await runVisionDailyDigest(projectPath, { day, llmConfig: TEST_LLM })
    expect(res2.newlyCaptioned).toBe(0)
    expect(captionImageMock).not.toHaveBeenCalled()
    expect(res2.suggestionsAdded).toBe(0) // already suggested, no duplicate
  })

  it("consumes mobile-synced 随身相机 Markdown diary directly without requiring raw JPEGs on Desktop", async () => {
    const projectPath = "D:/Vault"
    const day = "2026-12-19"
    const diaryRel = `raw/sources/社交信息/随身相机/2026/12月/${day}.md`
    const diaryAbs = `${projectPath}/${diaryRel}`
    mockDirs.add(`${projectPath}/raw/sources`)
    mockFiles.set(
      diaryAbs,
      [
        `# ${day} 随身相机视觉日记`,
        "",
        "> 共接收 **12** 张 · 端侧过滤废片 4 张 / 重复帧 3 张 · 提炼高价值记录 **2** 条",
        "",
        "## 今日待跟进线索",
        "",
        "- [ ] [14:20] 确认网关签名接口联调时间",
        "- [ ] [16:05] 发送硬件测试报告给产品组",
        "",
        "## 高价值视觉记录",
        "",
        "### 14:20 · 会议室白板联调评审 `工作` ★",
        "- **场景**：研发三楼会议室",
        "- **提炼**：白板上梳理了网关签名与重放校验接口时间表",
      ].join("\n"),
    )

    const extracted = extractActionItemsFromVisionDiaryMarkdown(mockFiles.get(diaryAbs) ?? "")
    expect(extracted).toEqual([
      {
        title: "确认网关签名接口联调时间",
        reason: "来自手机端随身相机视觉日记（14:20）",
        bucket: "today",
      },
      {
        title: "发送硬件测试报告给产品组",
        reason: "来自手机端随身相机视觉日记（16:05）",
        bucket: "today",
      },
    ])

    const found = await findSyncedVisionDiaryMdForDay(projectPath, day)
    expect(found?.relPath).toBe(diaryRel)

    // Desktop runVisionDailyDigest should immediately bind to the mobile-synced .md without calling VLM
    const res = await runVisionDailyDigest(projectPath, { day })
    expect(res.fromMobileDiary).toBe(true)
    expect(res.photoCount).toBe(0)
    expect(res.digestRelPath).toBe(diaryRel)
    expect(res.suggestionsAdded).toBe(2)
    expect(captionImageMock).not.toHaveBeenCalled()
    expect(streamChatMock).not.toHaveBeenCalled()

    const suggestionsRaw = mockFiles.get(`${projectPath}/.llm-wiki/todo-suggestions.json`) ?? "[]"
    const suggestions = JSON.parse(suggestionsRaw) as Array<{ title: string; reason: string }>
    expect(suggestions.map((s) => s.title)).toEqual([
      "发送硬件测试报告给产品组",
      "确认网关签名接口联调时间",
    ])

    // Also verify kb-today-todos allows 随身相机 paths and strips [HH:mm] cleanly
    expect(isAllowedPersonalSourcePath(diaryRel)).toBe(true)
    expect(isAllowedPersonalSourcePath("raw/sources/随身相机/2026-12/线下视觉摘要.md")).toBe(true)

    const refreshed = await refreshTodosFromKnowledgeBase({
      projectPath,
      fileTree: [
        {
          name: `${day}.md`,
          path: diaryAbs,
          is_dir: false,
        },
      ],
      existingTodos: [],
    })
    expect(refreshed.map((t) => t.title)).toContain("确认网关签名接口联调时间")
    expect(refreshed.every((t) => !t.title.startsWith("[14:20]"))).toBe(true)
  })
})
