import { Effect, Logger } from "effect"
if (process.argv.includes("--version")) {
  console.log("2.5.1")
} else {
  if (process.argv[2] !== "serve" || !process.argv.includes("--stdio")) throw new Error("Android host requires serve --stdio")
  const { ServerProcess } = await import("../src/server-process")
  await Effect.runPromise(ServerProcess.run({mode:"stdio",hostname:"127.0.0.1",port:0}).pipe(Effect.provide(Logger.layer([], {mergeWithExisting:false}))))
}
