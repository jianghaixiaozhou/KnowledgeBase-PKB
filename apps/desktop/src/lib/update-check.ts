/**
 * Lightweight update checker: hits the GitHub Releases API for the
 * repo's `latest` release, compares against the app's build-time
 * version, and returns a status the UI can surface. We intentionally
 * don't download or install — the user gets a "new version available"
 * hint in Settings → About and a button that opens the GitHub
 * release page in their browser. See `update-store.ts` for the UI
 * state layer and `about-section.tsx` for the surfacing.
 *
 * Why not tauri-plugin-updater: a real auto-install flow needs Tauri-
 * signed release manifests plus a paid Windows code-signing cert to
 * avoid SmartScreen warnings. Worth doing later, but for a free OSS
 * distribution a polite "here's the new version, click to download"
 * covers 95% of the value.
 */

import { invoke } from "@tauri-apps/api/core"
import { listen } from "@tauri-apps/api/event"
import { getHttpFetch, isFetchNetworkError } from "./tauri-fetch"

/** The subset of the GitHub release API response we care about. */
/**
 * Map any GitHub release-related URL to that repo's
 * `/releases/latest` form. Two reasons we prefer the canonical
 * `/latest` URL over the API-returned `html_url`:
 *
 *   - `html_url` for a release object is `/releases/tag/<tag>`
 *     (tag-specific). If a newer release ships between when we
 *     notified the user and when they click, sending them to the
 *     tag page gives them a stale view; `/releases/latest` always
 *     follows GitHub's redirect to whatever is genuinely latest.
 *
 *   - The bare `/releases` listing URL (sometimes used as a stub)
 *     shows a paginated list whose default sort isn't strictly
 *     "newest first" once a repo has many releases — the user
 *     might land on the page and not see the new version above
 *     the fold.
 *
 * Idempotent: passing an already-`/latest` URL returns it
 * unchanged. Falls through with the original URL when the input
 * doesn't look like a github.com release link (don't break random
 * external URLs).
 */
export function toLatestReleaseUrl(htmlUrl: string): string {
  const m = htmlUrl.match(/^(https?:\/\/github\.com\/[^/]+\/[^/]+)\/releases(?:\/.*)?$/i)
  if (!m) return htmlUrl
  return `${m[1]}/releases/latest`
}

export interface GithubRelease {
  tag_name: string          // e.g. "v0.3.10"
  name: string              // display title
  body: string              // markdown release notes
  html_url: string          // browser URL for the release page
  published_at: string      // ISO timestamp
  installer_url?: string    // direct Windows setup.exe / .msi asset URL
  installer_name?: string   // filename of the installer asset
}

export interface AppUpdateProgress {
  downloadedBytes: number
  totalBytes: number
  percent: number
  stage: "connecting" | "downloading" | "launching"
}

export type UpdateStatus =
  | { kind: "available"; local: string; remote: string; release: GithubRelease }
  | { kind: "up-to-date"; local: string; remote: string }
  | { kind: "error"; local: string; message: string }

/**
 * Strict semver-ish comparison of two "MAJOR.MINOR.PATCH" strings.
 * We don't use pre-release tags or build metadata in this project, so
 * a plain three-component numeric compare is enough and avoids pulling
 * in the `semver` npm package just for this.
 *
 * Returns true iff `remote` is strictly greater than `local`. A leading
 * `v` on either side is tolerated; anything non-numeric in a slot
 * defaults to 0 (so a weirdly-shaped remote tag can't trigger a false
 * upgrade).
 */
export function isNewer(remote: string, local: string): boolean {
  const parse = (s: string): [number, number, number] => {
    const [a = 0, b = 0, c = 0] = s
      .replace(/^v/, "")
      .split(".")
      .map((n) => {
        const v = parseInt(n, 10)
        return Number.isFinite(v) ? v : 0
      })
    return [a, b, c]
  }
  const [ra, rb, rc] = parse(remote)
  const [la, lb, lc] = parse(local)
  if (ra !== la) return ra > la
  if (rb !== lb) return rb > lb
  return rc > lc
}

/**
 * Fetch the latest release from a GitHub repo. Returns null on any
 * failure (network / rate-limit / 404 when no release exists yet).
 * Doesn't throw — the caller's job is to render the failure as an
 * "error" status, not to log it or alert the user.
 *
 * Routes through the Tauri HTTP plugin so it stays consistent with the
 * rest of the app's third-party traffic and doesn't depend on the
 * webview's CORS policy for api.github.com (which is permissive today
 * but might not always be).
 */
export const GITHUB_UPDATE_TOKEN_KEY = "arkmind_github_update_token"

export function getSavedGithubUpdateToken(): string {
  try {
    return (typeof localStorage !== "undefined" ? localStorage.getItem(GITHUB_UPDATE_TOKEN_KEY) : "")?.trim() ?? ""
  } catch {
    return ""
  }
}

export function saveGithubUpdateToken(token: string): void {
  try {
    if (typeof localStorage === "undefined") return
    const trimmed = token.trim()
    if (trimmed) {
      localStorage.setItem(GITHUB_UPDATE_TOKEN_KEY, trimmed)
    } else {
      localStorage.removeItem(GITHUB_UPDATE_TOKEN_KEY)
    }
  } catch {
    // ignore storage errors
  }
}

function pickWindowsInstaller(assets: any): { url?: string; name?: string } {
  if (!Array.isArray(assets)) return {}
  const exe = assets.find((a: any) => String(a?.name ?? "").toLowerCase().endsWith("-setup.exe"))
    ?? assets.find((a: any) => String(a?.name ?? "").toLowerCase().endsWith(".exe"))
  const msi = assets.find((a: any) => String(a?.name ?? "").toLowerCase().endsWith(".msi"))
  const chosen = exe ?? msi
  if (!chosen || typeof chosen.browser_download_url !== "string") return {}
  return { url: chosen.browser_download_url, name: String(chosen.name ?? "ArkMind-setup.exe") }
}

function toGithubRelease(data: any): GithubRelease | null {
  if (typeof data?.tag_name === "string" && typeof data?.html_url === "string") {
    const installer = pickWindowsInstaller(data?.assets)
    return {
      tag_name: data.tag_name,
      name: typeof data.name === "string" ? data.name : data.tag_name,
      body: typeof data.body === "string" ? data.body : "",
      html_url: data.html_url,
      published_at: typeof data.published_at === "string" ? data.published_at : "",
      installer_url: installer.url,
      installer_name: installer.name,
    }
  }
  return null
}

export async function downloadAndInstallUpdate(
  installerUrl: string,
  installerName: string,
  onProgress?: (p: AppUpdateProgress) => void,
): Promise<string> {
  let unlisten: (() => void) | null = null
  if (onProgress) {
    unlisten = await listen<AppUpdateProgress>("app-update-progress", (evt) => {
      onProgress(evt.payload)
    })
  }
  try {
    const token = getSavedGithubUpdateToken()
    return await invoke<string>("download_and_install_update", {
      downloadUrl: installerUrl,
      fileName: installerName,
      githubToken: token || null,
    })
  } finally {
    if (unlisten) unlisten()
  }
}

function isDesktopRelease(item: any): boolean {
  if (!item || item.draft || item.prerelease) return false
  const tag = String(item.tag_name ?? "").toLowerCase()
  if (tag.startsWith("mobile-")) return false
  if (Array.isArray(item.assets) && item.assets.length > 0) {
    const hasDesktopAsset = item.assets.some((a: any) => {
      const n = String(a?.name ?? "").toLowerCase()
      return n.endsWith(".msi") || n.endsWith(".exe") || n.endsWith(".zip") || n.endsWith(".dmg") || n.endsWith(".appimage")
    })
    if (hasDesktopAsset) return true
    const onlyApk = item.assets.every((a: any) => {
      const n = String(a?.name ?? "").toLowerCase()
      return n.endsWith(".apk") || n === "latest.json"
    })
    if (onlyApk) return false
  }
  return true
}

export async function fetchLatestRelease(
  repo: string,
  token?: string,
): Promise<GithubRelease | null> {
  const effectiveToken = (token ?? getSavedGithubUpdateToken()).trim()
  const headers: Record<string, string> = {
    Accept: "application/vnd.github+json",
    "X-GitHub-Api-Version": "2022-11-28",
  }
  if (effectiveToken) {
    headers.Authorization = `Bearer ${effectiveToken}`
  }
  try {
    const httpFetch = await getHttpFetch()
    // Query recent releases first so mobile-only releases do not mask desktop releases
    const listResp = await httpFetch(
      `https://api.github.com/repos/${repo}/releases?per_page=20`,
      { method: "GET", headers },
    )
    if (listResp.ok) {
      const list = await listResp.json()
      if (Array.isArray(list)) {
        let best: GithubRelease | null = null
        for (const item of list) {
          if (!isDesktopRelease(item)) continue
          const rel = toGithubRelease(item)
          if (!rel) continue
          if (!best || isNewer(rel.tag_name, best.tag_name)) {
            best = rel
          }
        }
        if (best) return best
      }
    }
    const resp = await httpFetch(
      `https://api.github.com/repos/${repo}/releases/latest`,
      { method: "GET", headers },
    )
    if (!resp.ok) return null
    const data = await resp.json()
    return toGithubRelease(data)
  } catch (err) {
    if (isFetchNetworkError(err)) return null
    return null
  }
}

/**
 * End-to-end check: fetch + compare + package into a renderable
 * status. Callers pass in `currentVersion` from the build-time define
 * and `repo` from the project config — the module itself stays free
 * of environment coupling so it's easy to unit-test.
 */
export async function checkForUpdates(opts: {
  currentVersion: string
  repo: string
}): Promise<UpdateStatus> {
  const { currentVersion, repo } = opts
  const release = await fetchLatestRelease(repo)
  if (!release) {
    return {
      kind: "error",
      local: currentVersion,
      message: "Could not reach GitHub Releases API.",
    }
  }
  const remote = release.tag_name
  if (isNewer(remote, currentVersion)) {
    return {
      kind: "available",
      local: currentVersion,
      remote,
      release,
    }
  }
  return { kind: "up-to-date", local: currentVersion, remote }
}

/** Cache duration: don't re-hit the API if we checked more recently than this. */
// 1 hour cache between background checks. Originally 6h, shortened
// because users were going long stretches without learning about
// new releases. GitHub's anonymous /releases/latest endpoint allows
// 60 req/hour from the same IP, so even a user opening / closing
// the app dozens of times in an hour stays well under the limit
// (the cache itself prevents back-to-back hits within the window).
export const UPDATE_CHECK_CACHE_MS = 60 * 60 * 1000 // 1 hour
