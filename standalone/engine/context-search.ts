import { createHash } from "node:crypto"

type Source = { file: string, text: string }
type Candidate = { file: string, line: number, score: number, snippet: string, revision: string }
const terms = (value: string) => value.replace(/([a-z0-9])([A-Z])/g, "$1 $2")
  .toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? []
const maxRows = 64
const maxLines = 100_000
const maxBytes = 4 * 1024 * 1024

// Operates only on source bytes already authorized and read by code_intel. No
// background filesystem traversal, global source cache or external service.
export function searchContext(sources: readonly Source[], query: string, skip = 0) {
  if (query.length > 160 || !Number.isInteger(skip) || skip < 0 || skip >= maxRows) throw Error("Consulta ou pagina invalida")
  const wanted = [...new Set(terms(query).filter(word => word.length >= 2))]
  if (!wanted.length || wanted.length > 12) throw Error("Use de um a doze termos de pesquisa")
  if (sources.length > 100 || sources.reduce((n, source) => n + Buffer.byteLength(source.text), 0) > maxBytes) {
    throw Error("Limite de fontes excedido")
  }
  const rows: Candidate[] = []
  let scanned = 0
  let limited = false
  const compare = (a: Candidate, b: Candidate) => b.score - a.score ||
    (a.file < b.file ? -1 : a.file > b.file ? 1 : a.line - b.line)
  for (const source of sources) {
    if (scanned >= maxLines) { limited = true; break }
    const lines = source.text.split("\n", maxLines - scanned + 1)
    const revision = createHash("sha256").update(source.text).digest("hex")
    const fileTerms = new Set(terms(source.file))
    for (let i = 0; i < lines.length; i++) {
      if (scanned++ >= maxLines) { limited = true; break }
      if (lines[i].length > 4096) limited = true
      const text = lines[i].slice(0, 4096)
      const lineTerms = new Set(terms(text))
      const matched = wanted.filter(word => lineTerms.has(word))
      if (!matched.length) continue
      const score = matched.length * 5 + wanted.filter(word => fileTerms.has(word)).length * 2 +
        (matched.length === wanted.length ? 4 : 0) +
        (/\b(?:class|interface|def|fn|fun|function|struct|trait|enum)\b/.test(text) ? 2 : 0)
      const row = { file: source.file, line: i + 1, score, revision,
        snippet: lines.slice(Math.max(0, i - 1), i + 2).map((line, j) =>
          (Math.max(0, i - 1) + j + 1) + ": " + line.slice(0, 320)).join("\n") }
      // Bound retained candidates during the scan, not just the returned page.
      const overlap = rows.findIndex(other => other.file === row.file && Math.abs(other.line - row.line) <= 2)
      if (overlap >= 0) {
        if (compare(row, rows[overlap]) < 0) rows.splice(overlap, 1)
        else continue
      }
      rows.push(row)
      rows.sort(compare)
      if (rows.length > maxRows) { rows.pop(); limited = true }
    }
  }
  const page = rows.slice(skip, skip + 10)
  return { output: JSON.stringify({ scope: "Authorized source bytes only; lexical relevance, not resolved references.",
    scanned: Math.min(scanned, maxLines), limited, rows: page, next: skip + page.length < rows.length ? skip + page.length : undefined }) }
}
