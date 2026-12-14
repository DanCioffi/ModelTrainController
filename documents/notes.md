# Notes

The last six sets of notes on Model Train Controller, newest first, as of December 14, 2026. Each is as it was
written at the time, so later ones may overtake what an earlier one says, including what had been committed.

## 1. Do I still need the CSS?

No, you don't need to paste any CSS yourself. When you click **Done**, the app adds it to each dashboard you've ticked in its Dashboards section.

If you pasted my earlier CSS in by hand, delete it from the dashboard's CSS settings (gear icon, then **Advanced**, then **CSS**). Leave the block that starts with `/* Model Train Controller: wrap long names */` and finishes with `/* Model Train Controller: end */`. The app maintains that one and replaces it each time you click **Done**.

You would only need to paste CSS by hand for a dashboard that isn't ticked in the app. The app doesn't touch those.

## 2. Track 2 not cycling, and wrapping long names

I haven't found why track 2 isn't cycling. Nothing in the code would stop track 2 alone, so a setting is the most likely cause. I've changed the app so its page tells you which one, and I've rewritten the name wrapping. Neither change has run on your hub yet.

### Track 2 not cycling
Check these settings on track 2. The first three stop it from repeating:
- **Delay time is 0:** it runs once, then stays off. This is different from Start Delay, and it's the one I'd check first.
- **Run time is 0:** it runs continuously, so it never goes off and on.
- **Run time is longer than the app's longest-run limit:** it stops at the limit and stays off.
- **Start status is Off or Not Set:** it won't start until you turn it on by hand.

Two actions also end the cycle: turning it off at the outlet, or turning it off a second time from the dashboard while it's counting down.

The track list at the top of the app page now shows why a track is off and whether it repeats, for example:

> Off (run time is over). Does not repeat: its Delay time is 0, so it runs once for 5 minutes

**To see it:**
1. Paste [ModelTrainController.groovy](../ModelTrainController.groovy) into Apps Code and save.
2. Open the app, click **Done**, and let track 2 run until it stops.
3. Open the app again and send me track 2's line. If it says "Repeats" but the track doesn't, also send its lines from **Logs**.

### Wrapping long names
My first version tried to let the dashboard's own title wrap, and that didn't work. The app now hides that title and draws the name again over the bottom of the tile, which is the method people on the Hubitat forum use. In a browser test with stand-in tiles, "Virtual Switch - Christmas - Christmas Train" wrapped onto three lines.

Clicking **Done** updates the dashboards ticked in the app; then refresh the dashboard. If you pasted my earlier wrapping CSS in by hand, remove it. If you rename a device, click **Done** again so the tile picks up the new name.

I haven't committed or pushed any of this, and I suggest waiting until you've seen it work on the hub.

## 3. Wrapping long names, first version

> Replaced by note 2. The CSS below did not work and should not be used.

Yes, long device names now wrap onto a second line instead of being cut off. I haven't seen this on a real dashboard yet, so the look may need a small adjustment.

### Automatic, for the train tiles
1. Paste the new [ModelTrainController.groovy](../ModelTrainController.groovy) into **Apps Code** and save. The driver hasn't changed.
2. Open the app, make sure your dashboard is ticked under **Dashboards**, and click **Done**.
3. After about a minute, refresh the dashboard.

It wraps names on the master and track tiles only, including any you added by hand. Your other tiles and any custom CSS you already have stay as they are.

### By hand, for every tile on a dashboard
If you'd like every name on a dashboard to wrap, or want to try it before installing anything, open the dashboard's gear icon, go to **Advanced**, then **CSS**. Add this at the bottom and save:

```css
.tile-title {
  white-space: normal !important;
  overflow: visible !important;
  text-overflow: clip !important;
  overflow-wrap: anywhere !important;
  height: auto !important;
  line-height: 1.2 !important;
}
```

If a wrapped name covers part of the tile, make the tile a little taller, or add `font-size: 11px !important;` before the closing `}`. If it still doesn't look right, send me a screenshot and I'll adjust it.

## 4. Choosing dashboards in the app

The app can now put your trains on your dashboards for you, using the older style Hubitat Dashboards. I haven't been able to test this on a hub, and Hubitat has no official way to do it, so **try it on a new dashboard first**.

### How it works
1. In the new **Dashboards** section, open the dropdown checklist and tick the dashboards you want.
2. To make a new one, tick **+ Add a new dashboard** and type its name.
3. Click **Done**. Open the app again about a minute later to see what was added to each dashboard.

Only the master switch and the tracks' virtual devices are added, never your real outlets. The tiles go below anything already there:

| Device | Tiles added |
|---|---|
| Master switch | Switch |
| Every track | Switch with countdown |
| Motor Control and Dimmer tracks | Also a Dimmer tile, for setting the level |

Tracks you add later get their tiles the next time you click **Done**.

### Protecting your dashboards
- **It only adds.** It doesn't move or remove existing tiles and devices, though it may add rows to make room.
- **Backup first:** before the first change to a dashboard that already has tiles, it saves a copy of the layout in **File Manager**.
- **It stops if unsure:** if it can't read a dashboard properly, it leaves it alone and tells you why.
- **Deleted tiles stay deleted.** To get them back, untick the dashboard and click **Done**, then tick it and click **Done** again.

### Before you try it
- The built-in **Hubitat Dashboard** app must already be installed under **Apps**.
- **OAuth** must be enabled for Model Train Controller, or the countdown tiles won't work.
- Dashboards with a PIN or with LAN access turned off can't be updated.
- Close any open dashboard tabs first, so an old copy isn't saved over the new tiles.
- A future Hubitat update could break this feature. Your trains would still run normally.

**To install it:** paste the new [ModelTrainController.groovy](../ModelTrainController.groovy) into **Apps Code** and save. The driver hasn't changed. If something goes wrong, send me the message shown in the Dashboards section and any matching lines in **Logs**.

## 5. The repository's new name

This folder now points to your renamed repository, and I checked that it connects: https://github.com/DanCioffi/ModelTrainController

All your earlier commits are there, and your PC and GitHub match except for one small edit. I updated the repository name in [CLAUDE.md](../CLAUDE.md), and that's only on your PC so far.

The only thing still using the old name is the folder on this PC, `TrainOperations`. It works fine as it is. If you want to rename it, close VS Code first, rename it in File Explorer, then open the renamed folder. The GitHub link will still work, but this conversation may not show up there.

## 6. Fresh install after the rename

Everything in the code now uses the new name, including the hidden IDs. The old name is completely gone from the app and the driver. This version hasn't been run on a hub yet.

This time it has to be a **fresh install**, not an update over the old one.

### 1. Remove the old version first
1. Turn the **master switch off** and check that the real outlets are off.
2. Write down your settings for each track, including the master times, because they'll be deleted.
3. In **Apps**, open the old app and click **Remove**. This also deletes its virtual devices.
4. Delete the old entries from **Apps Code** and **Drivers Code**.

### 2. Install the new one
1. In **Drivers Code**, add [ModelTrainControllerTrackDriver.groovy](../ModelTrainControllerTrackDriver.groovy) and save.
2. In **Apps Code**, add [ModelTrainController.groovy](../ModelTrainController.groovy) and save. Then choose **OAuth**, **Enable OAuth in App**, and **Update**, or the countdown tiles won't work.
3. In **Apps**, choose **Add user app**, then **Model Train Controller**. Set up the master switch, your devices and your tracks, and click **Done**.
4. On your dashboards, allow the new virtual devices and add the tiles again. Update any rules that used the old ones.

### Still called TrainOperations
- **The GitHub repository:** on GitHub, open it, go to **Settings**, and change the name under **Repository name**. Tell me the new name and I'll update the link on this PC.
- **The folder on this PC:** I left it because it's open in VS Code and this chat is tied to it. To rename it, close VS Code first, rename it in File Explorer, then open the renamed folder. This conversation may not show up there.
