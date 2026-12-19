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
    const out: Array<{ name: string; path: string; is_dir: boolean }> = []
    for (const key of mockFiles.keys()) {
      if (key.startsWith(`${normDir}/`)) {
        const rest = key.slice(normDir.length + 1)
        if (!rest.includes("/")) {
          out.push({ name: rest, path: key, is_dir: false })
        }
      }
    }
    return out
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
  extractVisionDayFromSubdir,
  parseVisionPhotoTimeLabel,
  runVisionDailyDigest,
} from "./vision-daily-digest"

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
})
