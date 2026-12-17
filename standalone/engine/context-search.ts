import { createHash } from "node:crypto"
import { verifySnapshot, queryPageKey } from "./source-graph"

type Source = { file: string, text: string }
type Candidate = { file: string, line: number, column: number, score: number, snippet: string, revision: string, snippetTruncated?: boolean }
type Evidence = { row: Candidate, text: string }
const words = /[\p{L}\p{N}][\p{L}\p{N}\p{M}]*/gu
const identifierParts = /\p{Lu}+(?=\p{Lu}\p{Ll})|\p{Lu}?[\p{Ll}\p{N}]+[\p{M}\p{Ll}\p{N}]*|[\p{L}\p{N}][\p{L}\p{N}\p{M}]*/gu

function* lex(value: string) {
  for (const raw of value.matchAll(words)) {
    for (const part of raw[0].matchAll(identifierParts)) {
      yield { term: part[0].normalize("NFKD").replace(/\p{M}/gu, "").toLowerCase(), start: raw.index + part.index }
    }
  }
}
const terms = (value: string) => Array.from(lex(value), token => token.term)
// Changing ranking or selection invalidates continuations even if source bytes match.
const rankingVersion = 2
const maxRows = 64
const maxLines = 100_000
const maxBytes = 4 * 1024 * 1024

function excerpt(text: string, focus: number, width: number) {
  const from = Math.max(0, Math.min(focus - Math.floor(width / 4), text.length - width))
  // Columns are UTF-16 positions; rendered excerpts must not cut a surrogate pair.
  const start = from > 0 && /[\uDC00-\uDFFF]/.test(text[from]) ? from - 1 : from
  const end = Math.min(text.length, start + width)
  const stop = end < text.length && /[\uDC00-\uDFFF]/.test(text[end]) ? end + 1 : end
  return { value: (start ? "…" : "") + text.slice(start, stop) + (stop < text.length ? "…" : ""),
    clipped: start !== 0 || stop !== text.length }
}

// Operates only on source bytes already authorized and read by code_intel. No
// background filesystem traversal, global source cache or external service.
export function searchContext(sources: readonly Source[], query: string, skip = 0, budgetBytes = 8192, expected?: string, expectedKey?: string) {
  if (!Number.isInteger(budgetBytes) || budgetBytes < 1024 || budgetBytes > 16384) throw Error("Orcamento entre 1024 e 16384 bytes")
  if (query.length > 160 || !Number.isInteger(skip) || skip < 0 || skip >= maxRows) throw Error("Consulta ou pagina invalida")
  const wanted = [...new Set(terms(query).filter(word => word.length >= 2))]
  if (!wanted.length || wanted.length > 12) throw Error("Use de um a doze termos de pesquisa")
  if (sources.length > 100 || sources.reduce((n, source) => n + Buffer.byteLength(source.text), 0) > maxBytes) {
    throw Error("Limite de fontes excedido")
  }
  const snapshot = verifySnapshot(sources, expected)
  const pageKey = queryPageKey(snapshot, ["context_search", rankingVersion, query], expectedKey)
  const rows: Evidence[] = []
  const wantedSet = new Set(wanted)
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
      const text = lines[i].replace(/\r$/, "")
      let first = -1, phrase = -1, phraseStart = -1, phraseLength = 0
      const matched = new Set<string>()
      // Stream tokens; do not flatten a generated/minified line into a large array.
      for (const { term, start } of lex(text)) {
        if (wantedSet.has(term)) {
          if (first < 0) first = start
          matched.add(term)
        }
        if (phrase < 0 && wanted.length > 1) {
          if (term === wanted[phraseLength]) {
            if (!phraseLength) phraseStart = start
            if (++phraseLength === wanted.length) phrase = phraseStart
          } else {
            phraseLength = term === wanted[0] ? 1 : 0
            if (phraseLength) phraseStart = start
          }
        }
        if (matched.size === wanted.length && (wanted.length === 1 || phrase >= 0)) break
      }
      if (first < 0) continue
      const focus = phrase >= 0 ? phrase : first
      const score = matched.size * 5 + wanted.filter(word => fileTerms.has(word)).length * 2 +
        (matched.size === wanted.length ? 4 : 0) + (phrase >= 0 ? 3 : 0) +
        (/\b(?:class|interface|def|fn|fun|function|struct|trait|enum)\b/.test(text.slice(0, 128)) ? 2 : 0)
      const row: Candidate = { file: source.file, line: i + 1, column: focus + 1, score, revision, snippet: "" }
      // Bound retained candidates during the scan, not just the returned page.
      const overlaps = rows.filter(other => other.row.file === row.file && Math.abs(other.row.line - row.line) <= 2)
      if (overlaps.some(other => compare(row, other.row) >= 0)) continue
      for (const other of overlaps) rows.splice(rows.indexOf(other), 1)
      let clipped = false
      row.snippet = lines.slice(Math.max(0, i - 1), i + 2).map((line, j) => {
        const idx = Math.max(0, i - 1) + j
        const preview = excerpt(line.replace(/\r$/, ""), idx === i ? focus : 0, 320)
        clipped ||= preview.clipped
        return (idx + 1) + ": " + preview.value
      }).join("\n")
      if (clipped) row.snippetTruncated = true
      rows.push({ row, text })
      rows.sort((left, right) => compare(left.row, right.row))
      if (rows.length > maxRows) { rows.pop(); limited = true }
    }
  }
  const page: Candidate[] = []
  let cursor = skip
  let omittedOversize = 0
  const serialize = (items: Candidate[], end: number, omitted: number) => JSON.stringify({
    scope: "Authorized source bytes only; lexical relevance, not resolved references.",
    snapshot, pageKey, scanned: Math.min(scanned, maxLines), limited, candidates: rows.length, budgetBytes,
    omittedOversize: omitted, rows: items, next: end < rows.length ? end : undefined,
  })
  // Budget the actual UTF-8 JSON (including metadata and escaping). Reserve room
  // for counters; if a path alone cannot fit, advance past it explicitly.
  while (cursor < rows.length && page.length < 10) {
    const { row, text } = rows[cursor]
    if (Buffer.byteLength(serialize([...page, row], cursor + 1, omittedOversize)) <= budgetBytes - 64) {
      page.push(row); cursor++; continue
    }
    if (page.length) break
    // If surrounding lines do not fit, prioritize the matched evidence.
    let accepted = false
    for (const width of [240, 120, 60, 24, 0]) {
      const compact: Candidate = { ...row, snippet: width ? row.line + ": " + excerpt(text, row.column - 1, width).value : "",
        snippetTruncated: true }
      if (Buffer.byteLength(serialize([compact], cursor + 1, omittedOversize)) > budgetBytes - 64) continue
      page.push(compact); accepted = true; break
    }
    if (!accepted) omittedOversize++
    cursor++
  }
  const output = serialize(page, cursor, omittedOversize)
  if (Buffer.byteLength(output) > budgetBytes) throw Error("Resposta excede o orcamento")
  return { output }
}
