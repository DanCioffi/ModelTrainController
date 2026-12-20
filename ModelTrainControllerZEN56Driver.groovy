/**
 * Model Train Controller ZEN56 - a Zooz ZEN56 800LR RGBW dimmer as four separate dimmers, one train to a channel.
 *
 * Version 1.2. It has its own number, apart from the app's.
 *
 * Written 2026-12-20 at the owner's request ("can you write a custom driver for hubitat for the ZEN56"), for four DC
 * tracks on one ZEN56, as in documents/ZEN56-Four-Trains-Wiring.png. Hubitat's own driver offers only one colour for
 * the whole device, so the app had to mix every train's level into one colour, leaving 1 or 2% on a channel meant to be
 * off. This driver makes a child dimmer for each channel, R, G, B and W, and sets each one exactly.
 *
 * Every change sends all four channels at once, from the levels kept here, so no channel is ever left to whatever the
 * device last had. The device's own master level is kept at full while any channel is on, and set to 0 with them all off.
 * A child shows what the ZEN56 reports, never what was asked of it: the app tells a stuck train by the child's state.
 *
 * Not yet run on a ZEN56 (2026-12-20). Before any train goes on, check each channel's output with a meter.
 * It needs parameter 16 at 1, the ZEN56's default, which is when the ZEN56 takes colour commands at all.
 */
metadata {
  definition(name: "Model Train Controller ZEN56", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerZEN56Driver.groovy") {
    capability "Actuator"
    capability "Switch"
    capability "SwitchLevel"
    capability "Refresh"
    capability "Configuration"

    command "allChannelsOff"
    command "recreateChannels"
    command "removeOtherChildren"
  }

  preferences {
    input name: "firstTrack", type: "number", title: "First track number",
          description: "The channel devices are Motor Control - Track this number to this number + 3. Use 5 on a second ZEN56.",
          range: "1..996", defaultValue: 1
    input name: "whiteComponent", type: "enum", title: "Colour component of the W channel",
          description: "Warm white on the ZEN56. Change it only if the White child does not work the W output.",
          options: ["warmWhite": "Warm white", "coldWhite": "Cold white"], defaultValue: "warmWhite"
    input name: "param1", type: "enum", title: "1. After a power failure",
          options: ["0": "Off (best for trains)", "1": "On", "2": "As it was"], defaultValue: "0"
    input name: "param8", type: "number", title: "8. Colour cross-fade, seconds (0 instant, best for trains)",
          range: "0..99", defaultValue: 0
    input name: "param11", type: "number", title: "11. Z-Wave ramp on, seconds (0 instant, 100 as physical)",
          range: "0..100", defaultValue: 0
    input name: "param12", type: "number", title: "12. Z-Wave ramp off, seconds (0 instant, 100 as physical)",
          range: "0..100", defaultValue: 0
    input name: "param9", type: "number", title: "9. Wall switch ramp on, seconds", range: "0..99", defaultValue: 5
    input name: "param10", type: "number", title: "10. Wall switch ramp off, seconds", range: "0..99", defaultValue: 5
    input name: "param2", type: "enum", title: "2. S1 switch type",
          options: ["1": "Momentary", "2": "Toggle, any change", "3": "Toggle, up on and down off", "4": "3-way"],
          defaultValue: "1"
    input name: "param3", type: "enum", title: "3. S2 switch type",
          options: ["1": "Momentary", "2": "Toggle, any change", "3": "Toggle, up on and down off", "4": "3-way"],
          defaultValue: "1"
    input name: "param4", type: "enum", title: "4. S1 scene control", options: ["0": "Off", "1": "On"], defaultValue: "1"
    input name: "param5", type: "enum", title: "5. S2 scene control", options: ["0": "Off", "1": "On"], defaultValue: "1"
    input name: "param6", type: "enum", title: "6. S2 input", options: ["0": "Off", "1": "On"], defaultValue: "0"
    input name: "param7", type: "enum", title: "7. S2 works the W channel", options: ["0": "No", "1": "Yes"],
          defaultValue: "0"
    input name: "param13", type: "number", title: "13. Auto turn-off timer for the whole device (0 off)",
          range: "0..65535", defaultValue: 0
    input name: "param14", type: "number", title: "14. Auto turn-on timer for the whole device (0 off)",
          range: "0..65535", defaultValue: 0
    input name: "param15", type: "enum", title: "15. Unit of the timers", options: ["1": "Minutes", "2": "Seconds"],
          defaultValue: "1"
    input name: "param18", type: "enum", title: "18. LED indicator", options: ["0": "Always off", "1": "On with the dimmer"],
          defaultValue: "1"
    input name: "param19", type: "enum", title: "19. Inclusion from the wall switch", options: ["0": "Off", "1": "On"],
          defaultValue: "1"
    input name: "param20", type: "enum", title: "20. Scene multi-tap", options: ["0": "Off", "1": "On"], defaultValue: "1"
    input name: "logEnable", type: "bool", title: "Debug logging, for 30 minutes", defaultValue: false
    input name: "txtEnable", type: "bool", title: "Log each channel's changes", defaultValue: true
  }
}

// Each channel, its colour component and its child's network id ending.
private Map channels() {
  return ["R": "red", "G": "green", "B": "blue", "W": (settings.whiteComponent ?: "warmWhite")]
}

// The colour names 1.0 gave its children, kept only to recognise them for renaming.
private Map channelNames() {
  return ["R": "Red", "G": "Green", "B": "Blue", "W": "White"]
}

// The owner's names for the four (2026-12-20, 1.1: "label each one Motor Control - Track 1 - 4"), in the order of the
// outputs, R, G, B, W, numbered on from First track number, with no colour shown (1.2: "number each child individually,
// I don't need the color displayed either").
private String channelLabel(String ch) {
  int first = (settings.firstTrack ?: 1) as Integer
  return "Motor Control - Track " + (first + ["R", "G", "B", "W"].indexOf(ch))
}

// A label this driver gave, by its numbering or 1.0's colour names, is brought up to date. One the owner typed is kept.
private boolean givenLabel(String label) {
  return label == null || label ==~ /Motor Control - Track \d+/ ||
         channelNames().values().any { label == device.displayName + " " + it }
}

private List ourIds() {
  return channels().keySet().collect { device.deviceNetworkId + "-" + it }
}

// Zooz's numbers for the colour components, used to ask for one.
private Map componentIds() {
  return ["warmWhite": 0, "coldWhite": 1, "red": 2, "green": 3, "blue": 4]
}

// Parameter 17, the colour animations, is always sent as 0: an animation would run the trains in its own pattern.
// Parameter 16 is never sent: changing it needs the ZEN56 included again, and at 0 it takes no colour commands.
private Map parameterSizes() {
  return [1: 1, 2: 1, 3: 1, 4: 1, 5: 1, 6: 1, 7: 1, 8: 1, 9: 1, 10: 1, 11: 1, 12: 1, 13: 4, 14: 4, 15: 1, 18: 1, 19: 1, 20: 1]
}

// --- Lifecycle ----------------------------------------------------------------------------------------------------

void installed() {
  log.info "${device.displayName}: installed"
  state.levels = ["R": 0, "G": 0, "B": 0, "W": 0]
  configure()
}

void updated() {
  log.info "${device.displayName}: preferences saved"
  if (logEnable) runIn(1800, "logsOff")
  configure()
}

void configure() {
  createChannels()
  renameChannels(false)
  listChildren()
  List cmds = []
  parameterSizes().each { number, size ->
    def value = settings["param" + number]
    if (value != null) {
      cmds << zwave.configurationV1.configurationSet(parameterNumber: number, size: size,
                                                     scaledConfigurationValue: value as Integer)
    }
  }
  cmds << zwave.configurationV1.configurationSet(parameterNumber: 17, size: 1, scaledConfigurationValue: 0)
  cmds << zwave.configurationV1.configurationGet(parameterNumber: 16)
  sendCommands(cmds, 300)
  runIn(5, "refresh")
}

void logsOff() {
  device.updateSetting("logEnable", [value: "false", type: "bool"])
  log.info "${device.displayName}: debug logging turned off"
}

// Generic Component Dimmer is the hub's own driver for a child dimmer, so nothing else needs installing for them. Not
// components: the Model Train Controller app must be able to pick each one as a track's device.
private void createChannels() {
  channels().keySet().each { ch ->
    String dni = device.deviceNetworkId + "-" + ch
    if (!getChildDevice(dni)) {
      String label = channelLabel(ch)
      try {
        addChildDevice("hubitat", "Generic Component Dimmer", dni, [name: label, label: label, isComponent: false])
        log.info "${device.displayName}: created ${label}"
      } catch (Exception e) {
        log.error "${device.displayName}: could not create ${label}: ${e.message}"
      }
    }
  }
}

// Makes any that are missing and gives all four their names again.
void recreateChannels() {
  createChannels()
  renameChannels(true)
  listChildren()
  refresh()
}

// Every child to its number. Recreate Channels renames all four; Configure and Save only those with a label of ours.
private void renameChannels(boolean all) {
  channels().keySet().each { ch ->
    def child = getChildDevice(device.deviceNetworkId + "-" + ch)
    if (child && child.label != channelLabel(ch) && (all || givenLabel(child.label))) {
      log.info "${device.displayName}: renaming ${child.label} to ${channelLabel(ch)}"
      child.setLabel(channelLabel(ch))
      child.setName(channelLabel(ch))
    }
  }
}

// Children left by another driver, such as the white device Hubitat's own ZEN56 driver makes, which this one cannot use
// (2026-12-20: "I only see 2 sub channel for white"). Take them out of the Model Train Controller app first.
void removeOtherChildren() {
  getChildDevices().findAll { !ourIds().contains(it.deviceNetworkId) }.each { child ->
    log.info "${device.displayName}: removing ${child.displayName}, which this driver did not make"
    try {
      deleteChildDevice(child.deviceNetworkId)
    } catch (Exception e) {
      log.error "${device.displayName}: could not remove ${child.displayName}: ${e.message}. Is it still used by an app?"
    }
  }
  listChildren()
}

// In the log, so what is under the ZEN56 can be seen whatever the Devices page shows.
private void listChildren() {
  getChildDevices().each { child ->
    String whose = ourIds().contains(child.deviceNetworkId) ? "this driver's" : "left by another driver"
    log.info "${device.displayName}: child ${child.displayName} (${whose})"
  }
}

// --- The parent's own commands ------------------------------------------------------------------------------------

// The parent is all four together. The trains each have a child; these are for turning everything at once.
void on() {
  channels().keySet().each { ch -> setChannel(ch, lastLevel(ch)) }
  sendLevels("all channels on")
}

void off() {
  allChannelsOff()
}

void allChannelsOff() {
  state.levels = ["R": 0, "G": 0, "B": 0, "W": 0]
  sendLevels("all channels off")
}

void setLevel(level, duration = null) {
  int wanted = percent(level)
  channels().keySet().each { ch -> setChannel(ch, wanted) }
  if (wanted > 0) channels().keySet().each { ch -> state["last" + ch] = wanted }
  sendLevels("all channels at ${wanted}%")
}

void refresh() {
  List cmds = [zwave.switchMultilevelV4.switchMultilevelGet()]
  channels().each { ch, component -> cmds << zwave.switchColorV3.switchColorGet(colorComponentId: componentIds()[component]) }
  sendCommands(cmds, 200)
}

// --- What the children ask --------------------------------------------------------------------------------------

void componentOn(cd) {
  String ch = channelOf(cd)
  if (!ch) return
  setChannel(ch, lastLevel(ch))
  sendLevels("${channelLabel(ch)} on")
}

void componentOff(cd) {
  String ch = channelOf(cd)
  if (!ch) return
  setChannel(ch, 0)
  sendLevels("${channelLabel(ch)} off")
}

void componentSetLevel(cd, level, duration = null) {
  String ch = channelOf(cd)
  if (!ch) return
  int wanted = percent(level)
  setChannel(ch, wanted)
  if (wanted > 0) state["last" + ch] = wanted
  sendLevels("${channelLabel(ch)} at ${wanted}%")
}

void componentRefresh(cd) {
  refresh()
}

// A train's speed is set, not ramped from a button held down.
void componentStartLevelChange(cd, direction) {
  log.warn "${cd.displayName}: Start Level Change is not used on a train channel"
}

void componentStopLevelChange(cd) {
}

private String channelOf(cd) {
  String dni = cd.deviceNetworkId
  return channels().keySet().find { dni == device.deviceNetworkId + "-" + it }
}

private Map levels() {
  if (state.levels == null) state.levels = ["R": 0, "G": 0, "B": 0, "W": 0]
  return state.levels
}

// Saved whole: a change inside a map kept in state is not reliably saved by itself.
private void setChannel(String ch, int level) {
  Map all = [:] + levels()
  all[ch] = level
  state.levels = all
}

private int lastLevel(String ch) {
  return (state["last" + ch] ?: 100) as Integer
}

private int percent(value) {
  int level = (value ?: 0) as Integer
  return level < 0 ? 0 : (level > 100 ? 100 : level)
}

// All four channels in one command, then the master level: full with any channel on, 0 with none. Read back a moment
// later, so each child shows what the ZEN56 has rather than what was asked.
private void sendLevels(String why) {
  Map wanted = levels()
  Map colour = [dimmingDuration: 0]
  channels().each { ch, component -> colour[component] = Math.round((wanted[ch] as Integer) * 2.55) as Integer }
  // The white component not in use is held at 0 too, so the W output has only one source.
  ["warmWhite", "coldWhite"].each { if (!colour.containsKey(it)) colour[it] = 0 }
  boolean anyOn = wanted.values().any { (it as Integer) > 0 }
  List cmds = [zwave.switchColorV3.switchColorSet(colour)]
  cmds << zwave.switchMultilevelV4.switchMultilevelSet(value: anyOn ? 99 : 0, dimmingDuration: 0)
  if (logEnable) log.debug "${device.displayName}: ${why}, sending ${colour}"
  sendCommands(cmds, 200)
  runIn(2, "refresh")
}

private void sendCommands(List cmds, int gap) {
  List actions = cmds.collect { zwaveSecureEncap(it) }
  sendHubCommand(new hubitat.device.HubMultiAction(delayBetween(actions, gap), hubitat.device.Protocol.ZWAVE))
}

// --- What the ZEN56 reports -------------------------------------------------------------------------------------

private Map commandClassVersions() {
  return [0x20: 1, 0x26: 4, 0x33: 3, 0x5B: 3, 0x6C: 1, 0x70: 1, 0x86: 3]
}

void parse(String description) {
  def cmd = zwave.parse(description, commandClassVersions())
  if (cmd) {
    zwaveEvent(cmd)
  } else if (logEnable) {
    log.debug "${device.displayName}: could not read ${description}"
  }
}

// S2 devices may ask for a reply to each report.
void zwaveEvent(hubitat.zwave.commands.supervisionv1.SupervisionGet cmd) {
  def inner = cmd.encapsulatedCommand(commandClassVersions())
  if (inner) zwaveEvent(inner)
  def report = zwave.supervisionV1.supervisionReport(sessionID: cmd.sessionID, reserved: 0, moreStatusUpdates: false,
                                                     status: 0xFF, duration: 0)
  sendHubCommand(new hubitat.device.HubAction(zwaveSecureEncap(report), hubitat.device.Protocol.ZWAVE))
}

void zwaveEvent(hubitat.zwave.commands.switchcolorv3.SwitchColorReport cmd) {
  String component = cmd.colorComponent
  if (component == null) component = componentIds().find { it.value == (cmd.colorComponentId as Integer) }?.key
  String ch = channels().find { it.value == component }?.key
  if (!ch) return
  def raw = cmd.targetValue != null ? cmd.targetValue : cmd.value
  state["reported" + ch] = Math.round(((raw ?: 0) as Integer) / 2.55) as Integer
  showChannel(ch)
}

void zwaveEvent(hubitat.zwave.commands.switchmultilevelv4.SwitchMultilevelReport cmd) {
  masterReported(cmd.targetValue != null ? cmd.targetValue : cmd.value)
}

void zwaveEvent(hubitat.zwave.commands.basicv1.BasicReport cmd) {
  masterReported(cmd.value)
}

// The wall switch, or the ZEN56's own timer, works the master level: all four channels at once.
private void masterReported(value) {
  int level = (value ?: 0) as Integer
  state.master = level
  sendEvent(name: "switch", value: level > 0 ? "on" : "off")
  if (level > 0) sendEvent(name: "level", value: level >= 99 ? 100 : level, unit: "%")
  channels().keySet().each { ch -> showChannel(ch) }
}

// A channel is on only while both it and the master are.
private void showChannel(String ch) {
  def child = getChildDevice(device.deviceNetworkId + "-" + ch)
  if (!child) return
  int level = (state["reported" + ch] ?: 0) as Integer
  boolean on = level > 0 && ((state.master ?: 0) as Integer) > 0
  List events = [[name: "switch", value: on ? "on" : "off", descriptionText: "${child.displayName} is ${on ? 'on' : 'off'}"]]
  if (level > 0) events << [name: "level", value: level, unit: "%", descriptionText: "${child.displayName} is at ${level}%"]
  if (txtEnable && child.currentValue("switch") != (on ? "on" : "off")) log.info "${child.displayName} is ${on ? 'on' : 'off'}"
  child.parse(events)
}

void zwaveEvent(hubitat.zwave.commands.configurationv1.ConfigurationReport cmd) {
  if (logEnable) log.debug "${device.displayName}: parameter ${cmd.parameterNumber} is ${cmd.scaledConfigurationValue}"
  if (cmd.parameterNumber == 16 && cmd.scaledConfigurationValue == 0) {
    log.warn "${device.displayName}: parameter 16 is 0, so the ZEN56 takes no colour commands and this driver cannot " +
             "work its channels. Set it to 1 and include the ZEN56 again, or use Hubitat's own driver."
  }
}

void zwaveEvent(hubitat.zwave.commands.centralscenev3.CentralSceneNotification cmd) {
  if (logEnable) log.debug "${device.displayName}: wall switch scene ${cmd.sceneNumber}, ${cmd.keyAttributes}"
}

void zwaveEvent(hubitat.zwave.Command cmd) {
  if (logEnable) log.debug "${device.displayName}: not used: ${cmd}"
}
