import { useTranslation } from "react-i18next"
import { ArrowLeftRight, FolderKanban } from "lucide-react"
import { Label } from "@/components/ui/label"
import { Button } from "@/components/ui/button"
import { useWikiStore } from "@/stores/wiki-store"
import type { CloseBehavior } from "@/stores/wiki-store"
import type { SettingsDraft, DraftSetter } from "../settings-types"

interface Props {
  draft: SettingsDraft
  setDraft: DraftSetter
  onSwitchProject?: () => void
}

const CLOSE_BEHAVIORS: Array<{ value: CloseBehavior; labelKey: string; hintKey: string }> = [
  {
    value: "ask",
    labelKey: "settings.sections.general.closeAsk",
    hintKey: "settings.sections.general.closeAskHint",
  },
  {
    value: "minimize",
    labelKey: "settings.sections.general.closeMinimize",
    hintKey: "settings.sections.general.closeMinimizeHint",
  },
  {
    value: "exit",
    labelKey: "settings.sections.general.closeExit",
    hintKey: "settings.sections.general.closeExitHint",
  },
]

export function GeneralSection({ draft, setDraft, onSwitchProject }: Props) {
  const { t } = useTranslation()
  const project = useWikiStore((s) => s.project)

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-semibold">
          {t("settings.sections.general.title", { defaultValue: "General" })}
        </h2>
        <p className="mt-1 text-sm text-muted-foreground">
          {t("settings.sections.general.description", {
            defaultValue: "Startup and window behavior for the desktop app.",
          })}
        </p>
      </div>

      {onSwitchProject && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border bg-card p-4 shadow-xs">
          <div className="min-w-0 space-y-1">
            <div className="flex items-center gap-2 text-sm font-medium">
              <FolderKanban className="h-4 w-4 text-primary" />
              <span>当前知识库：{project?.name ?? "未选择"}</span>
            </div>
            {project?.path && (
              <p className="truncate text-xs text-muted-foreground" title={project.path}>
                {project.path}
              </p>
            )}
          </div>
          <Button type="button" variant="outline" size="sm" onClick={onSwitchProject} className="gap-1.5">
            <ArrowLeftRight className="h-3.5 w-3.5" />
            <span>{t("nav.switchProject", { defaultValue: "切换项目" })}</span>
          </Button>
        </div>
      )}

      <label className="flex items-start gap-2">
        <input
          type="checkbox"
          checked={draft.autostart}
          onChange={(e) => setDraft("autostart", e.target.checked)}
          className="mt-0.5 h-4 w-4"
        />
        <div className="space-y-1">
          <span className="text-sm">
            {t("settings.sections.general.autostart", { defaultValue: "Launch at system startup" })}
          </span>
          <p className="text-xs text-muted-foreground">
            {t("settings.sections.general.autostartHint", {
              defaultValue: "Starts LLM Wiki automatically after you sign in to this computer.",
            })}
          </p>
        </div>
      </label>

      <div className="space-y-2">
        <Label>{t("settings.sections.general.closeBehavior", { defaultValue: "When closing the window" })}</Label>
        <div className="grid gap-2">
          {CLOSE_BEHAVIORS.map((option) => {
            const active = draft.closeBehavior === option.value
            return (
              <button
                key={option.value}
                type="button"
                onClick={() => setDraft("closeBehavior", option.value)}
                className={`rounded-md border px-3 py-2 text-left text-sm transition-colors ${
                  active
                    ? "border-primary bg-primary/10 text-foreground ring-1 ring-primary/30"
                    : "border-border hover:bg-accent"
                }`}
              >
                <span className="font-medium">{t(option.labelKey)}</span>
                <span className="mt-0.5 block text-xs text-muted-foreground">
                  {t(option.hintKey)}
                </span>
              </button>
            )
          })}
        </div>
        <p className="text-xs text-muted-foreground">
          {t("settings.sections.general.closeBehaviorHint", {
            defaultValue: "This setting applies when you click the title-bar close button. The tray menu can still quit the app directly.",
          })}
        </p>
      </div>
    </div>
  )
}
