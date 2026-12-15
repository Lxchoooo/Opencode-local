import { test, expect } from "bun:test"
import { attempt } from "../engine/analysis"

test("retries remain session scoped, deterministic, and bounded in time", () => {
  let time = 1000
  const now = () => time
  const retry = () => attempt("retry-fixture", "edit", { file: "a.ts", text: "new" }, "Max", now)
  retry().fail("tool")
  attempt("retry-fixture", "edit", { text: "new", file: "a.ts" }, "Max", now).fail("tool")
  expect(retry().blocked).toBeTrue()
  expect(retry().count).toBe(2)
  expect(retry().kind).toBe("tool")
  expect(retry().retryAfterMs).toBe(60000)
  expect(attempt("different-session", "edit", { file: "a.ts", text: "new" }, "Max", now).blocked).toBeFalse()
  expect(attempt("retry-fixture", "edit", { file: "a.ts", text: "corrected" }, "Max", now).blocked).toBeFalse()
  time += 60001
  expect(retry().blocked).toBeFalse()
  expect(retry().count).toBe(0)
  retry().fail()
  retry().pass()
  expect(retry().count).toBe(0)
})
