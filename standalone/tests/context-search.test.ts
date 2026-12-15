import { test, expect } from "bun:test"
import { searchContext } from "../engine/context-search"

test("context search ranks authorized snippets across languages", () => {
  const sources = [{ file: "/project/cache.ts", text: "// header\nfunction refreshCache() {}\n// tail" },
    { file: "/project/other.kt", text: "fun refresh() {}\nval irrelevant = 1" },
    { file: "/project/notes.py", text: "print('unrelated')" }]
  const report = JSON.parse(searchContext(sources, "refresh cache").output)
  expect(report.rows.map((row: { file: string }) => row.file)).toEqual(["/project/cache.ts", "/project/other.kt"])
  expect(report.rows[0].line).toBe(2)
  expect(report.rows[0].revision.length).toBe(64)
  expect(report.rows[0].snippet.includes("2: function refreshCache")).toBeTrue()
  expect(JSON.parse(searchContext(sources, "unmatched").output).rows).toEqual([])
})

test("context search bounds retained evidence and validates input", () => {
  const source = { file: "a.rs", text: Array.from({ length: 240 }, (_, i) => i % 3 === 0 ? "fn search() {}" : "// x").join("\n") }
  const first = JSON.parse(searchContext([source], "search").output)
  expect(first.rows.length).toBe(10)
  expect(first.limited).toBeTrue()
  expect(first.next).toBe(10)
  const second = JSON.parse(searchContext([source], "search", first.next).output)
  expect(second.rows[0].line > first.rows[0].line).toBeTrue()
  expect(() => searchContext([source], "!")).toThrow()
  expect(() => searchContext([source], "search", -1)).toThrow()
})
