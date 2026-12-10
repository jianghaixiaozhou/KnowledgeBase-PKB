import { describe, it, expect, beforeEach, vi } from "vitest"

// Mock fs so the tests don't touch real disk.
vi.mock("@/commands/fs", () => ({
  readFile: vi.fn(),
  writeFile: vi.fn(),
  fileExists: vi.fn(),
}))

import {
  checkIngestCache,
  isTextSourceAlreadyIngested,
  migrateLegacyIngestCacheHashes,
  saveIngestCache,
} from "./ingest-cache"
import { readFile, writeFile, fileExists } from "@/commands/fs"

const mockReadFile = vi.mocked(readFile)
const mockWriteFile = vi.mocked(writeFile)
const mockFileExists = vi.mocked(fileExists)

beforeEach(() => {
  mockReadFile.mockReset()
  mockWriteFile.mockReset()
  mockFileExists.mockReset()
  mockWriteFile.mockResolvedValue(undefined as unknown as void)
})

describe("ingest-cache — checkIngestCache", () => {
  it("returns null when no entry exists", async () => {
    mockReadFile.mockResolvedValue(JSON.stringify({ entries: {} }))
    const result = await checkIngestCache("/project", "foo.pdf", "content")
    expect(result).toBeNull()
  })

  it("returns cached filesWritten when hash matches AND all files exist", async () => {
    // Pre-seed cache with a hash matching "hello".
    // We compute the expected hash by running saveIngestCache first in
    // a controlled round-trip, then feeding the same JSON back in.
    let persisted = ""
    mockReadFile.mockImplementation(async () => persisted || JSON.stringify({ entries: {} }))
    mockWriteFile.mockImplementation(async (_p: string, c: string) => {
      persisted = c
    })
    await saveIngestCache("/project", "foo.pdf", "hello", [
      "wiki/sources/foo.md",
      "wiki/entities/bar.md",
    ])

    mockFileExists.mockResolvedValue(true)
    const result = await checkIngestCache("/project", "foo.pdf", "hello")
    expect(result).toEqual(["wiki/sources/foo.md", "wiki/entities/bar.md"])
  })

  it("returns null when hash matches but a cached file no longer exists on disk", async () => {
    // Prime cache, then simulate user deleting one of the written files.
    let persisted = ""
    mockReadFile.mockImplementation(async () => persisted || JSON.stringify({ entries: {} }))
    mockWriteFile.mockImplementation(async (_p: string, c: string) => {
      persisted = c
    })
    await saveIngestCache("/project", "foo.pdf", "hello", [
      "wiki/sources/foo.md",
      "wiki/entities/bar.md",
    ])

    // wiki/entities/bar.md has been deleted since the cache was written.
    mockFileExists.mockImplementation(async (p: string) => {
      return !p.includes("entities/bar.md")
    })

    const result = await checkIngestCache("/project", "foo.pdf", "hello")
    expect(result).toBeNull()
  })

  it("returns null when the content hash no longer matches (cache stale on content change)", async () => {
    let persisted = ""
    mockReadFile.mockImplementation(async () => persisted || JSON.stringify({ entries: {} }))
    mockWriteFile.mockImplementation(async (_p: string, c: string) => {
      persisted = c
    })
    await saveIngestCache("/project", "foo.pdf", "hello", ["wiki/sources/foo.md"])

    const result = await checkIngestCache("/project", "foo.pdf", "different content")
    expect(result).toBeNull()
  })

  it("returns null if fileExists itself throws (safer to re-ingest than to trust)", async () => {
    let persisted = ""
    mockReadFile.mockImplementation(async () => persisted || JSON.stringify({ entries: {} }))
    mockWriteFile.mockImplementation(async (_p: string, c: string) => {
      persisted = c
    })
    await saveIngestCache("/project", "foo.pdf", "hello", ["wiki/sources/foo.md"])

    mockFileExists.mockRejectedValue(new Error("stat failed"))

    const result = await checkIngestCache("/project", "foo.pdf", "hello")
    expect(result).toBeNull()
  })

  it.each([
    ["daily/2026-12-10.md", 'type: "mobile-daily"', 'updated_at: "2026-12-10T09:00:00+08:00"'],
    ["recordings/Resound-Memory/README.md", 'title: "Recordings"', '更新: "2026-12-10 09:00 +08:00"'],
  ])("ignores generated timestamps for %s but detects body changes", async (source, header, updated) => {
    const output = ["wiki/sources/report.md"]
    const original = ["---", header, updated, "---", "# Report", "Original body"].join("\n")
    let persisted = JSON.stringify({ entries: {} })
    let onDisk = original
    mockReadFile.mockImplementation(async (path) => path.endsWith("ingest-cache.json") ? persisted : onDisk)
    mockWriteFile.mockImplementation(async (_path, content) => { persisted = content })
    mockFileExists.mockResolvedValue(true)

    await saveIngestCache("/project", source, original, output)
    onDisk = original.replace("09:00", "11:00").replace(/\n/g, "\r\n")
    expect(await checkIngestCache("/project", source, onDisk)).toEqual(output)
    expect(await isTextSourceAlreadyIngested("/project", source, "raw/sources/" + source)).toBe(true)

    onDisk = onDisk.replace("Original body", "Changed body")
    expect(await checkIngestCache("/project", source, onDisk)).toBeNull()
    expect(await isTextSourceAlreadyIngested("/project", source, "raw/sources/" + source)).toBe(false)
  })

  it("keeps dates in ordinary user-authored frontmatter meaningful", async () => {
    let persisted = JSON.stringify({ entries: {} })
    mockReadFile.mockImplementation(async () => persisted)
    mockWriteFile.mockImplementation(async (_path, content) => { persisted = content })
    const content = '---\nupdated_at: "2026-12-10T09:00:00+08:00"\n---\n# User notes'

    await saveIngestCache("/project", "notes.md", content, ["wiki/sources/notes.md"])
    expect(await checkIngestCache("/project", "notes.md", content.replace("09:00", "11:00"))).toBeNull()
  })

  it("ignores entry count changes only in Resound-Memory usage manuals, not daily records", async () => {
    const output = ["wiki/sources/manual.md"]
    const manual = [
      "---",
      '类型: "使用说明"',
      '更新: "2026-12-10 09:00 +08:00"',
      "来源: 自动生成，请勿手动修改（改了会被覆盖）",
      "条数: 29",
      "---",
      "# 记忆 · Resound-Memory",
    ].join("\n")
    const daily = [
      "---",
      '类型: "每日记录"',
      '更新: "2026-12-10 09:00 +08:00"',
      "来源: 自动生成，请勿手动修改（改了会被覆盖）",
      "条数: 67",
      "---",
      "# Daily",
    ].join("\n")

    let persisted = JSON.stringify({ entries: {} })
    mockReadFile.mockImplementation(async () => persisted)
    mockWriteFile.mockImplementation(async (_path, content) => { persisted = content })
    mockFileExists.mockResolvedValue(true)

    await saveIngestCache("/project", "recordings/Resound-Memory/README.md", manual, output)
    const refreshedManual = manual.replace("09:00", "15:33").replace("条数: 29", "条数: 30")
    expect(
      await checkIngestCache("/project", "recordings/Resound-Memory/README.md", refreshedManual),
    ).toEqual(output)

    await saveIngestCache("/project", "recordings/Resound-Memory/daily/2026-12-10.md", daily, output)
    const expandedDaily = daily.replace("09:00", "15:33").replace("条数: 67", "条数: 68")
    expect(
      await checkIngestCache("/project", "recordings/Resound-Memory/daily/2026-12-10.md", expandedDaily),
    ).toBeNull()
  })

  it("migrates legacy cache hashes on startup so later timestamp refreshes remain cache hits", async () => {
    const source = "日常录音/Resound-Memory/daily/2026-11/2026-11-23-Mon_daily-record.md"
    const original = [
      "---",
      '类型: "每日记录"',
      '更新: "2026-12-07 11:35 +08:00"',
      "来源: 自动生成，请勿手动修改（改了会被覆盖）",
      "条数: 95",
      "---",
      "# 2026-11-23",
      "Original transcript body",
    ].join("\n")

    // Compute legacy hash (before 更新: stripping existed).
    const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(original))
    const legacyHash = Array.from(new Uint8Array(digest))
      .map((b) => b.toString(16).padStart(2, "0"))
      .join("")

    let persisted = JSON.stringify({
      entries: {
        [source]: {
          hash: legacyHash,
          timestamp: 1700000000000,
          filesWritten: ["wiki/sources/2026-11-23.md"],
        },
      },
    })
    let onDisk = original
    mockReadFile.mockImplementation(async (path) =>
      path.endsWith("ingest-cache.json") ? persisted : onDisk,
    )
    mockWriteFile.mockImplementation(async (_path, content) => { persisted = content })
    mockFileExists.mockResolvedValue(true)

    const migratedCount = await migrateLegacyIngestCacheHashes("/project")
    expect(migratedCount).toBe(1)

    // Subsequent startup is a no-op once hashMigrationVersion is stored.
    expect(await migrateLegacyIngestCacheHashes("/project")).toBe(0)

    // Now Resound-Memory refreshes only the 更新: timestamp — cache must still hit!
    onDisk = original.replace("2026-12-07 11:35 +08:00", "2026-12-10 14:55 +08:00")
    expect(await isTextSourceAlreadyIngested("/project", source, `raw/sources/${source}`)).toBe(true)
    expect(await checkIngestCache("/project", source, onDisk)).toEqual(["wiki/sources/2026-11-23.md"])

    // Real body change is still detected.
    onDisk = onDisk.replace("Original transcript body", "Updated transcript body")
    expect(await isTextSourceAlreadyIngested("/project", source, `raw/sources/${source}`)).toBe(false)
  })
})
