import { test, expect } from "bun:test"
import { searchContext } from "../engine/context-search"
import { queryPageKey } from "../engine/source-graph"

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


test("context pages respect UTF-8 budgets and make forward progress past large results", () => {
  const text = Array.from({ length: 100 }, (_, i) => i % 4 === 0 ? "fun procurar() {} // " + "á".repeat(500) : "漢".repeat(500)).join("\n")
  const sources = [{ file: "/" + "x".repeat(3000) + ".kt", text: "fun procurar() {}" }, { file: "a.kt", text }]
  let next = 0, pages = 0, omitted = 0, seen = new Set<number>()
  do {
    const output = searchContext(sources, "procurar", next, 1024).output
    expect(Buffer.byteLength(output) <= 1024).toBeTrue()
    const result = JSON.parse(output)
    omitted += result.omittedOversize
    for (const row of result.rows) {
      expect(seen.has(row.line)).toBeFalse()
      seen.add(row.line)
    }
    if (result.next === undefined) break
    expect(result.next > next).toBeTrue()
    next = result.next
    expect(++pages < 64).toBeTrue()
  } while (true)
  expect(omitted).toBe(1)
  expect(seen.size).toBe(25)
  expect(() => searchContext(sources, "procurar", 0, 999)).toThrow()
})

test("context search matches identifiers and accents and ranks exact token phrases", () => {
  const sources = [
    { file: "controls.kt", text: "fun parse HTTP something configuração() {}\n\n\nfun parseHTTPConfiguração() {}" },
  ]
  const report = JSON.parse(searchContext(sources, "http configuração").output)
  expect(report.rows.map((row: { line: number }) => row.line)).toEqual([4, 1])
  expect(report.rows[0].column).toBe(10)
  expect(report.rows[0].snippet).toContain("parseHTTPConfiguração")
  expect(JSON.parse(searchContext(sources, "HTTPConfiguração").output).rows[0].line).toBe(4)
  expect(JSON.parse(searchContext(sources, "http config").output).rows[0].line).toBe(1)
})

test("context search locates long-line evidence and keeps it in compact UTF-8 paging", () => {
  const line = "😀".repeat(2300) + "const STATUS_RETRY = true;" + "漢".repeat(300)
  const text = "界".repeat(500) + "\r\n" + line + "\r\n" + "é".repeat(500)
  const sources = [{ file: "generated.ts", text }]
  const result = searchContext(sources, "status retry", 0, 1024).output
  expect(Buffer.byteLength(result)).toBeLessThanOrEqual(1024)
  const report = JSON.parse(result)
  expect(report.rows).toHaveLength(1)
  expect(report.rows[0]).toMatchObject({ line: 2, column: 4607, snippetTruncated: true })
  expect(report.rows[0].snippet).toContain("STATUS_RETRY")
  expect(report.rows[0].snippet).not.toMatch(/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/)
  expect(report.rows[0].snippet).not.toContain("\r")
})

test("context pages remain bound to ordered sources and query", () => {
  const sources = [{ file: "one.py", text: "def refreshCache():\n    pass" }, { file: "two.rs", text: "fn refresh_cache() {}" }]
  const report = JSON.parse(searchContext(sources, "refresh cache").output)
  const oldKey = queryPageKey(report.snapshot, ["context_search", "refresh cache"])
  expect(report.pageKey).not.toBe(oldKey)
  expect(() => searchContext(sources, "refresh cache", 1, 1024, report.snapshot, oldKey)).toThrow(/restart at skip=0/)
  expect(() => searchContext([...sources].reverse(), "refresh cache", 1, 1024, report.snapshot, report.pageKey)).toThrow(/snapshot/)
  expect(() => searchContext(sources, "refresh", 1, 1024, report.snapshot, report.pageKey)).toThrow(/query/)
  expect(JSON.parse(searchContext(sources, "refresh cache", 1, 1024, report.snapshot, report.pageKey).output).rows).toHaveLength(1)
})
