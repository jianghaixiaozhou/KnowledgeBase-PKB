import { useWikiStore } from "@/stores/wiki-store"
import { enqueueIngest } from "./ingest-queue"
import { hasUsableLlm } from "@/lib/has-usable-llm"
import { refreshProjectFileTree } from "@/lib/project-file-tree-refresh"

const ACTIVE_POLL_INTERVAL = 8000 // Poll every 8s only while window is focused
let intervalId: ReturnType<typeof setInterval> | null = null
let focusHandler: (() => void) | null = null
let inFlight = false

async function pollPendingClipsOnce() {
  if (inFlight) return
  inFlight = true
  try {
    const res = await fetch("http://127.0.0.1:19827/clips/pending", { method: "GET" })
    const data = await res.json()

    if (!data.ok || !data.clips || data.clips.length === 0) return

    const store = useWikiStore.getState()
    const project = store.project

    for (const clip of data.clips) {
      const clipProjectPath: string = clip.projectPath
      const clipFilePath: string = clip.filePath

      if (project && clipProjectPath === project.path) {
        await refreshProjectFileTree(project.path, { projectId: project.id })
        if (hasUsableLlm(store.llmConfig)) {
          enqueueIngest(project.id, clipFilePath).catch((err) => {
            console.error("Failed to enqueue web clip:", err)
          })
        }
      }
    }
  } catch {
    // Server not running or network error — silently ignore
  } finally {
    inFlight = false
  }
}

/**
 * Start polling the clip server for new web clips.
 * Pauses automatically when the window is in the background to minimize WebView2 CPU usage,
 * and checks immediately when the window regains focus.
 */
export function startClipWatcher() {
  if (intervalId) return

  intervalId = setInterval(() => {
    if (document.hidden || !document.hasFocus()) return
    void pollPendingClipsOnce()
  }, ACTIVE_POLL_INTERVAL)

  focusHandler = () => {
    if (!document.hidden && document.hasFocus()) {
      void pollPendingClipsOnce()
    }
  }
  window.addEventListener("focus", focusHandler)
}

export function stopClipWatcher() {
  if (intervalId) {
    clearInterval(intervalId)
    intervalId = null
  }
  if (focusHandler) {
    window.removeEventListener("focus", focusHandler)
    focusHandler = null
  }
}
