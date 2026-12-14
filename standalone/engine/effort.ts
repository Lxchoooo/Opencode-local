import fs from "node:fs"

export type Effort = "light" | "standard" | "thorough"

export function currentEffort(legacy = process.env.OC_STRATEGY): Effort {
  const file = process.env.OC_HARNESS_EFFORT_FILE
  if (file) {
    try {
      const stats = fs.lstatSync(file)
      if (stats.isFile() && stats.size <= 16) {
        const value = fs.readFileSync(file, "utf8").trim()
        if (value === "light" || value === "standard" || value === "thorough") return value
      }
    } catch {
      // A missing setting uses the migrated default.
    }
  }
  return legacy === "Fast" ? "light" : legacy === "Max" ? "thorough" : "standard"
}
