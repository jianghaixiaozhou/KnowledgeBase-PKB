import { readFile, writeFile } from "@/commands/fs"
import { parseFrontmatter } from "@/lib/frontmatter"
import { loadProjectWikiSchemaRouting } from "@/lib/wiki-schema"

export interface OntologyEntityTypeSpec {
  dir?: string
  requiredFields?: string[]
  allowedStates?: string[]
  description?: string
}

export interface ProjectOntology {
  version: number
  updatedAt: number
  /** Canonical entity type definitions, merged with schema.md Page Types */
  entityTypes: Record<string, OntologyEntityTypeSpec>
  /** Alias -> canonical entity name mapping (case-insensitive matching) */
  aliases: Record<string, string>
  /** Standard typed relation labels supported by this knowledge base */
  relations: string[]
}

export interface OntologyValidationIssue {
  path: string
  field?: string
  severity: "warning" | "info"
  message: string
}

const ONTOLOGY_REL_PATH = ".llm-wiki/ontology.json"
const FEEDBACK_RULES_REL_PATH = ".llm-wiki/feedback-rules.md"
const MAX_FEEDBACK_RULES = 40

export const DEFAULT_ONTOLOGY_RELATIONS = [
  "belongs_to",
  "depends_on",
  "blocks",
  "related_to",
  "supersedes",
]

export function createDefaultOntology(): ProjectOntology {
  return {
    version: 1,
    updatedAt: Date.now(),
    entityTypes: {},
    aliases: {},
    relations: [...DEFAULT_ONTOLOGY_RELATIONS],
  }
}

function joinProjectPath(projectPath: string, relPath: string): string {
  return `${projectPath.replace(/[\\/]+$/, "")}/${relPath.replace(/^\/+/, "")}`
}

export async function loadProjectOntology(projectPath: string): Promise<ProjectOntology> {
  const base = createDefaultOntology()
  try {
    const raw = await readFile(joinProjectPath(projectPath, ONTOLOGY_REL_PATH))
    if (raw.trim()) {
      const parsed = JSON.parse(raw) as Partial<ProjectOntology>
      if (parsed && typeof parsed === "object") {
        if (typeof parsed.version === "number") base.version = parsed.version
        if (typeof parsed.updatedAt === "number") base.updatedAt = parsed.updatedAt
        if (parsed.entityTypes && typeof parsed.entityTypes === "object") {
          base.entityTypes = { ...parsed.entityTypes }
        }
        if (parsed.aliases && typeof parsed.aliases === "object") {
          for (const [k, v] of Object.entries(parsed.aliases)) {
            if (typeof k === "string" && typeof v === "string" && k.trim() && v.trim()) {
              base.aliases[k.trim()] = v.trim()
            }
          }
        }
        if (Array.isArray(parsed.relations) && parsed.relations.length > 0) {
          base.relations = parsed.relations.filter(
            (r): r is string => typeof r === "string" && r.trim().length > 0,
          )
        }
      }
    }
  } catch {
    // Missing or unreadable ontology.json — fall back to schema.md + defaults.
  }

  // Merge directory routing from schema.md so schema.md remains compatible.
  try {
    const routing = await loadProjectWikiSchemaRouting(projectPath)
    if (routing) {
      for (const [typeName, dir] of Object.entries(routing.typeDirs)) {
        const existing = base.entityTypes[typeName] ?? {}
        if (!existing.dir) {
          base.entityTypes[typeName] = { ...existing, dir }
        }
      }
    }
  } catch {
    // ignore schema.md read errors
  }

  return base
}

export async function saveProjectOntology(
  projectPath: string,
  ontology: ProjectOntology,
): Promise<void> {
  const payload: ProjectOntology = {
    ...ontology,
    version: ontology.version || 1,
    updatedAt: Date.now(),
  }
  await writeFile(
    joinProjectPath(projectPath, ONTOLOGY_REL_PATH),
    JSON.stringify(payload, null, 2),
  )
}

/**
 * Replace known aliases in text with their canonical entity names (longest-first,
 * case-insensitive) so downstream deduplication and matching unify naming drift.
 */
export function normalizeWithAliases(
  text: string,
  aliases: Record<string, string>,
): string {
  const entries = Object.entries(aliases)
    .filter(([alias, canonical]) => alias.trim().length >= 2 && canonical.trim().length > 0)
    .sort((a, b) => b[0].length - a[0].length)
  if (entries.length === 0) return text

  let out = text
  for (const [alias, canonical] of entries) {
    const escaped = alias.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
    out = out.replace(new RegExp(escaped, "gi"), canonical)
  }
  return out
}

/**
 * FDE feedback hook: record a newly discovered entity alias (e.g. after merging
 * duplicate pages or resolving entity reviews) into `.llm-wiki/ontology.json`.
 */
export async function registerOntologyAlias(
  projectPath: string,
  alias: string,
  canonical: string,
): Promise<boolean> {
  const cleanAlias = alias.trim()
  const cleanCanonical = canonical.trim()
  if (
    !cleanAlias ||
    !cleanCanonical ||
    cleanAlias.toLowerCase() === cleanCanonical.toLowerCase()
  ) {
    return false
  }
  const ontology = await loadProjectOntology(projectPath)
  if (ontology.aliases[cleanAlias] === cleanCanonical) {
    return false
  }
  ontology.aliases[cleanAlias] = cleanCanonical
  await saveProjectOntology(projectPath, ontology)
  return true
}

/**
 * Validate a Wiki page's frontmatter against declared Ontology entity rules
 * (requiredFields, allowedStates).
 */
export function validatePageAgainstOntology(
  relPath: string,
  markdown: string,
  ontology: ProjectOntology,
): OntologyValidationIssue[] {
  const issues: OntologyValidationIssue[] = []
  const { frontmatter } = parseFrontmatter(markdown)
  if (!frontmatter) return issues
  const rawType = typeof frontmatter.type === "string" ? frontmatter.type.trim() : ""
  if (!rawType) return issues

  const spec = ontology.entityTypes[rawType]
  if (!spec) return issues

  if (Array.isArray(spec.requiredFields)) {
    for (const field of spec.requiredFields) {
      const value = frontmatter[field]
      const missing =
        value === undefined ||
        value === null ||
        (typeof value === "string" && value.trim() === "") ||
        (Array.isArray(value) && value.length === 0)
      if (missing) {
        issues.push({
          path: relPath,
          field,
          severity: "warning",
          message: `Ontology [${rawType}] 缺少必填字段: ${field}`,
        })
      }
    }
  }

  if (Array.isArray(spec.allowedStates) && spec.allowedStates.length > 0) {
    const status = typeof frontmatter.status === "string" ? frontmatter.status.trim() : ""
    if (status && !spec.allowedStates.includes(status)) {
      issues.push({
        path: relPath,
        field: "status",
        severity: "warning",
        message: `Ontology [${rawType}] 状态 "${status}" 不在允许集合 (${spec.allowedStates.join(", ")}) 中`,
      })
    }
  }

  return issues
}

/**
 * Load user-corrected FDE feedback rules from `.llm-wiki/feedback-rules.md`.
 */
export async function loadFeedbackRules(projectPath: string): Promise<string[]> {
  try {
    const raw = await readFile(joinProjectPath(projectPath, FEEDBACK_RULES_REL_PATH))
    return raw
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter((line) => line.startsWith("- "))
      .map((line) => line.slice(2).trim())
      .filter((line) => line.length > 0)
      .slice(-MAX_FEEDBACK_RULES)
  } catch {
    return []
  }
}

/**
 * Append a concise negative/correction rule to `.llm-wiki/feedback-rules.md`
 * (deduplicated, bounded to MAX_FEEDBACK_RULES) so subsequent AI todo extraction
 * and agent runs avoid repeating the same mistake.
 */
export async function appendFeedbackRule(
  projectPath: string,
  rule: string,
): Promise<boolean> {
  const clean = rule.replace(/\s+/g, " ").trim()
  if (!clean) return false
  const existing = await loadFeedbackRules(projectPath)
  const lower = clean.toLowerCase()
  if (existing.some((item) => item.toLowerCase() === lower)) {
    return false
  }
  const next = [...existing, clean].slice(-MAX_FEEDBACK_RULES)
  const content = [
    "# FDE Feedback Rules (Auto-Learned)",
    "",
    "Rules automatically recorded from user corrections (deleted AI todos, merged entities, review fixes).",
    "",
    ...next.map((item) => `- ${item}`),
    "",
  ].join("\n")
  await writeFile(joinProjectPath(projectPath, FEEDBACK_RULES_REL_PATH), content)
  return true
}
