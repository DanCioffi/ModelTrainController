# TrainOperations

A Hubitat app, written in Groovy, that turns model trains on and off on a schedule.

## Status

Written 2026-12-14, and not yet compiled or run on a hub. Update this line once it has been.

- `TrainOperations.groovy` - the parent app: master virtual switch, track list, longest-run limit,
  debug logging, and a check of every track once a minute.
- `TrainOperationsTrack.groovy` - the child app, one per track: devices, start status, run and delay
  times, schedule, and the track's own virtual switch.

## What it does

Model trains are plugged into switches, relays or motor controls that Hubitat controls. The app's
whole job is to decide when those go on and when they go off, and to be trustworthy about the off.

- **Master switch.** On, the tracks may run; off, every track shuts down and stays down.
- **Start status**: On, Delay (with its minutes), Off, or Not Set (same as Off). It applies when the
  master is turned on or, for a track with a schedule, when the schedule's window begins.
- **Run time** in minutes; 0 is continuous, up to the parent's longest-run limit (12 hours unless
  changed).
- **Delay time** in minutes off between runs; 0 means run once. Not the same as the start delay.
- **Schedule**: a window between two of set time, sunset and sunrise, on chosen days.
- **Track virtual switch**: shows whether the track is on, and is the manual override. Devices found
  on while their track is off are turned off again within a minute.

The child is a four-phase machine (off, delay, running, resting). Change the phase before touching a
switch: the virtual switch's handler tells the app's own commands from the owner's by comparing the
two. The child uses `atomicState` only; do not add `state` beside it.

## The platform, and what it forbids

Hubitat Elevation runs apps in a **sandboxed subset of Groovy** on the hub itself. This is not a
normal JVM and not a normal Groovy script:

- No file system, no `new File(...)`, no threads, no arbitrary `import`. If a solution needs any of
  those, it is the wrong solution for this platform.
- Methods must finish quickly. The hub kills long-running work, so never sleep, busy-wait, or poll
  in a loop to pass time - hand the wait to `runIn()` and return.
- There is no local build and no compiler here. Code is checked by pasting it into the hub's Apps
  Code editor and saving; a syntax error shows up there, not in Visual Studio.
- Persisted data is `state` (a map saved between executions) and `atomicState` (written through
  immediately, for values a second execution may read mid-flight). User choices live in `settings`,
  written by `input` elements, and are read-only to the app.

## App structure

A Hubitat app is one Groovy file with a `definition()` block, a `preferences` block listing its
pages, and lifecycle methods the hub calls:

- `installed()` - first save. Usually just calls `initialize()`.
- `updated()` - every later save. Must `unsubscribe()` and `unschedule()` before calling
  `initialize()`, or old subscriptions and old schedules survive alongside the new ones. Stale
  schedules are the most common cause of a train turning itself on at the wrong hour.
- `initialize()` - the one place that sets up subscriptions and schedules.
- `uninstalled()` - leave the trains off, not mid-run.

If the app grows past one schedule, prefer a parent app holding the device list and global settings
with one child app per schedule, over a single app with numbered inputs. Children are added through
`app(name:, appName:, namespace:, title:, multiple: true)` and declare `parent: "<namespace>:<parent name>"`.

## Scheduling

- `schedule(cronExpression, "handlerName")` for recurring times. Hubitat's cron is Quartz-style, so
  it has a **seconds field first** and uses `?` for the day-of-week or day-of-month it is not
  constraining: `"0 0 19 * * ?"` is 7:00 pm daily.
- `runIn(seconds, "handlerName")` for a one-shot delay. It replaces any pending call to the same
  handler unless `[overwrite: false]` is passed - usually the behaviour you want, since it makes a
  re-save idempotent.
- `runOnce(dateTime, "handlerName")` for a single future moment.
- Time inputs come back as ISO strings, not dates. Turn them into today's instant with
  `timeToday(settings.startTime, location.timeZone)`, and always go through `location.timeZone`
  rather than the JVM default.
- Sunrise and sunset shift daily. Re-derive them each day inside the handler rather than computing
  one cron expression at install time and trusting it in June.

Name every handler as a string, not a closure reference, and keep handlers small enough that reading
one tells you what the trains will do.

## Devices

Select trains with a capability input rather than a hard-coded device:

```groovy
input "trains", "capability.switch", title: "Trains", multiple: true, required: true
```

Act on the whole list (`trains.on()`, `trains.off()`) and treat a missing or removed device as a
normal condition, not an error - people unplug things.

## Logging

Follow the platform convention: a `logEnable` boolean input, `if (logEnable) log.debug "..."` for
detail, and `log.info` for the events an owner would want in the log a week later - each on and each
off, with which schedule caused it. Turn debug logging off automatically after half an hour with
`runIn(1800, "logsOff")`, so a hub left in debug does not fill its log.

## Deploying and testing

There is no test suite and no `dotnet test` equivalent. The loop is: edit here, paste into the hub's
Apps Code editor, save, then watch Logs while the schedule fires. When a change is hard to observe,
shorten the interval temporarily rather than waiting for 7:00 pm.

If this is ever published, it goes out through Hubitat Package Manager: a `packageManifest.json`
beside the app pointing at raw GitHub URLs, and a matching `importUrl` in `definition()` so the hub
can pull updates in place.

## Safety

These switches carry power to motors and transformers on a layout nobody is watching. An app bug
that leaves a train running all night is a physical problem, not a log entry. So:

- Off is the safe state. If the app cannot tell what it should be doing, it turns things off.
- Every on must have a scheduled off that does not depend on the same timer firing correctly - a
  maximum run time enforced separately is worth the extra code.
- `uninstalled()`, and a disabled app, leave the trains off.

## Conventions

- Prose comments that say why, with the date of the decision, in the style used across the sibling
  `ConferenceManagement` project. A comment that restates the code earns nothing.
- Two-space indent, and the Hubitat idiom (`settings.foo`, `state.foo`) over clever Groovy.
- This folder sits under Visual Studio 2026 for convenience only. Nothing here is a .NET project,
  and no `.csproj`, `.slnx`, or `global.json` belongs in it.
