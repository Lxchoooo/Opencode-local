export type VerificationState = "pending" | "running" | "passed" | "failed" | "interrupted" | "stale" | "unverified"

type VerificationReason = "shell-started" | "shell-exited" | "shell-failed" | "shell-interrupted" |
  "runtime-restarted" | "dependency-rerun" | "dependency-no-longer-passed" | "revision-changed" | "revision-unavailable"

type EventDetail =
  | { kind: "plan-created" }
  | { kind: "plan-replaced", previousPlan: string }
  | { kind: "step-state", step: string, from: VerificationState, to: VerificationState,
      reason: VerificationReason, attempt?: number }

type VerificationEvent = { sequence: number, at: number, plan: string } & EventDetail

export type VerificationHistory = { lastSequence: number, events: VerificationEvent[] }
type VersionedPlan = { id: string, history?: VerificationHistory }

const retainedEvents = 24

export function recordVerificationEvent(plan: VersionedPlan, detail: EventDetail) {
  plan.history ??= { lastSequence: 0, events: [] }
  const sequence = ++plan.history.lastSequence
  if (detail.kind === "step-state" && detail.to === "running") detail.attempt = sequence
  plan.history.events.push({ sequence, at: Date.now(), plan: plan.id, ...detail })
  if (plan.history.events.length > retainedEvents) plan.history.events.shift()
  return sequence
}

export function verificationHistory(plan?: VersionedPlan) {
  const history = plan?.history
  return {
    version: 1,
    latestSequence: history?.lastSequence ?? 0,
    omitted: (history?.lastSequence ?? 0) - (history?.events.length ?? 0),
    events: history?.events ?? [],
  }
}
