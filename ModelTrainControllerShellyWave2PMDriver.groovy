/**
 * Model Train Controller Shelly Wave 2PM - a Shelly Wave 2PM LR as two relays, each a child device with its own power.
 *
 * Version 1.0. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("Add drivers for the following ... Shelly Wave 2PM LR"). The Shelly's two
 * outputs, O1 and O2, are Z-Wave endpoints 1 and 2. Each becomes a Generic Component Metering Switch child, named
 * after this device with " - O1" or " - O2" until renamed, which the Model Train Controller app can give to a track or
 * accessory as its Switch, Outlet or Relay. The parent is both outputs together.
 *
 * A child shows only what the Shelly reports. Configure writes an off into each output after Safety off hours
 * (parameters 19 and 21, in seconds, at most 32535 s, so 9 hours is the longest), never an auto-on, and off after a
 * power cut, so each relay stops a train without the hub. Parameters 23 and 24 (normally open or closed) are never
 * sent: set wrong, off would power the train. Each output is limited by the Shelly to 7 A, and both to 14 A.
 *
 * The reports from each output come to the hub through the multichannel Lifeline, which Configure sets.
 * Parameters from Shelly's documentation page for the Wave 2PM US LR (2026-12-28). Not yet run on a real device.
 */
metadata {
  definition(name: "Model Train Controller Shelly Wave 2PM", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerShellyWave2PMDriver.groovy") {
    capability "Actuator"
    capability "Switch"
    capability "PowerMeter"
    capability "EnergyMeter"
    capability "Refresh"
    capability "Configuration"

    attribute "alarm", "string"

    command "recreateChannels"
    command "resetEnergy"

    fingerprint mfr: "0460", prod: "0002", deviceId: "0081", deviceJoinName: "Shelly Wave 2PM LR"
  }

  preferences {
    input name: "safetyHours", type: "number", title: "Safety off, hours (0 never)",
          description: "Each output turns itself off after this long on, with or without the hub. At most 9.",
          range: "0..9", defaultValue: 9
    input name: "restore", type: "enum", title: "17 and 18. After a power failure",
          options: ["1": "Off (best for trains)", "0": "As it was"], defaultValue: "1"
    input name: "param1", type: "enum", title: "1. SW1 input type",
          options: ["0": "Momentary push button", "1": "Toggle, closed is on", "2": "Toggle, any change"], defaultValue: "2"
    input name: "param2", type: "enum", title: "2. SW2 input type",
          options: ["0": "Momentary push button", "1": "Toggle, closed is on", "2": "Toggle, any change"], defaultValue: "2"
    input name: "powerChange", type: "number", title: "36 and 37. Report power on a change of this many %, 0 never",
          range: "0..100", defaultValue: 50
    input name: "powerInterval", type: "number", title: "39 and 40. Fewest seconds between power reports (under 30 can crowd the network)",
          range: "0..120", defaultValue: 30
    input name: "logEnable", type: "bool", title: "Debug logging, for 30 minutes", defaultValue: false
    input name: "txtEnable", type: "bool", title: "Log each on and off", defaultValue: true
  }
}

private List endpoints() {
  return [1, 2]
}

private String childId(int ep) {
  return device.deviceNetworkId + "-O" + ep
}

// --- Lifecycle ----------------------------------------------------------------------------------------------------

void installed() {
  log.info "${device.displayName}: installed"
  configure()
}

void updated() {
  log.info "${device.displayName}: preferences saved"
  if (logEnable) runIn(1800, "logsOff")
  configure()
}

void logsOff() {
  device.updateSetting("logEnable", [value: "false", type: "bool"])
  log.info "${device.displayName}: debug logging turned off"
}

void configure() {
  createChannels()
  int restore = (settings.restore ?: "1") as Integer
  int change = (settings.powerChange != null ? settings.powerChange : 50) as Integer
  int interval = (settings.powerInterval != null ? settings.powerInterval : 30) as Integer
  List cmds = []
  // Reports from each endpoint, encapsulated, rather than only the root's.
  cmds << zwave.associationV2.associationRemove(groupingIdentifier: 1, nodeId: [zwaveHubNodeId])
  cmds << zwave.multiChannelAssociationV3.multiChannelAssociationSet(groupingIdentifier: 1,
            multiChannelNodeIds: [[nodeId: zwaveHubNodeId, bitAddress: 0, endPointId: 0]])
  cmds << setParam(19, 2, safetySeconds())
  cmds << setParam(21, 2, safetySeconds())
  cmds << setParam(20, 2, 0)      // auto-on: never
  cmds << setParam(22, 2, 0)
  cmds << setParam(25, 1, 0)      // the timers in seconds
  cmds << setParam(26, 1, 0)
  cmds << setParam(17, 1, restore)
  cmds << setParam(18, 1, restore)
  cmds << setParam(1, 1, (settings.param1 ?: "2") as Integer)
  cmds << setParam(2, 1, (settings.param2 ?: "2") as Integer)
  cmds << setParam(36, 1, change)
  cmds << setParam(37, 1, change)
  cmds << setParam(39, 1, interval)
  cmds << setParam(40, 1, interval)
  cmds << zwave.configurationV1.configurationGet(parameterNumber: 19)
  cmds << zwave.configurationV1.configurationGet(parameterNumber: 21)
  sendCommands(cmds.collect { zwaveSecureEncap(it) }, 300)
  runIn(6, "refresh")
}

private int safetySeconds() {
  int hours = (settings.safetyHours != null ? settings.safetyHours : 9) as Integer
  return Math.min(Math.max(hours, 0) * 3600, 32535)
}

private def setParam(int number, int size, int value) {
  return zwave.configurationV1.configurationSet(parameterNumber: number, size: size, scaledConfigurationValue: value)
}

// Not components: the Model Train Controller app must be able to pick each output as a track's device.
private void createChannels() {
  endpoints().each { ep ->
    if (!getChildDevice(childId(ep))) {
      String label = device.displayName + " - O" + ep
      try {
        addChildDevice("hubitat", "Generic Component Metering Switch", childId(ep), [name: label, label: label, isComponent: false])
        log.info "${device.displayName}: created ${label}"
      } catch (Exception e) {
        log.error "${device.displayName}: could not create ${label}: ${e.message}"
      }
    }
  }
}

void recreateChannels() {
  createChannels()
  refresh()
}

// --- Commands -----------------------------------------------------------------------------------------------------

void on() {
  sendCommands(endpoints().collect { ep -> endpointCmd(zwave.switchBinaryV1.switchBinarySet(switchValue: 0xFF), ep) }, 200)
  runIn(2, "refresh")
}

void off() {
  sendCommands(endpoints().collect { ep -> endpointCmd(zwave.switchBinaryV1.switchBinarySet(switchValue: 0x00), ep) }, 200)
  runIn(2, "refresh")
}

void refresh() {
  List cmds = []
  endpoints().each { ep ->
    cmds << endpointCmd(zwave.switchBinaryV1.switchBinaryGet(), ep)
    cmds << endpointCmd(zwave.meterV3.meterGet(scale: 2), ep)
    cmds << endpointCmd(zwave.meterV3.meterGet(scale: 0), ep)
  }
  cmds << zwaveSecureEncap(zwave.meterV3.meterGet(scale: 2))
  cmds << zwaveSecureEncap(zwave.meterV3.meterGet(scale: 0))
  sendCommands(cmds, 200)
}

void resetEnergy() {
  sendCommands([zwaveSecureEncap(zwave.meterV3.meterReset())], 0)
  runIn(2, "refresh")
}

void componentOn(cd) {
  Integer ep = endpointOf(cd)
  if (!ep) return
  sendCommands([endpointCmd(zwave.switchBinaryV1.switchBinarySet(switchValue: 0xFF), ep)], 0)
  runIn(2, "refresh")
}

void componentOff(cd) {
  Integer ep = endpointOf(cd)
  if (!ep) return
  sendCommands([endpointCmd(zwave.switchBinaryV1.switchBinarySet(switchValue: 0x00), ep)], 0)
  runIn(2, "refresh")
}

void componentRefresh(cd) {
  refresh()
}

void componentReset(cd) {
  resetEnergy()
}

private Integer endpointOf(cd) {
  return endpoints().find { childId(it) == cd.deviceNetworkId }
}

private String endpointCmd(cmd, int ep) {
  return zwaveSecureEncap(zwave.multiChannelV3.multiChannelCmdEncap(sourceEndPoint: 0, destinationEndPoint: ep).encapsulate(cmd))
}

private void sendCommands(List actions, int gap) {
  sendHubCommand(new hubitat.device.HubMultiAction(gap > 0 ? delayBetween(actions, gap) : actions, hubitat.device.Protocol.ZWAVE))
}

// --- What the Shelly reports --------------------------------------------------------------------------------------

private Map commandClassVersions() {
  return [0x20: 1, 0x25: 1, 0x32: 3, 0x60: 3, 0x6C: 1, 0x70: 1, 0x71: 3, 0x86: 2, 0x8E: 3]
}

void parse(String description) {
  def cmd = zwave.parse(description, commandClassVersions())
  if (cmd) {
    zwaveEvent(cmd, 0)
  } else if (logEnable) {
    log.debug "${device.displayName}: could not read ${description}"
  }
}

void zwaveEvent(hubitat.zwave.commands.multichannelv3.MultiChannelCmdEncap cmd, int ep) {
  def inner = cmd.encapsulatedCommand(commandClassVersions())
  if (inner) zwaveEvent(inner, cmd.sourceEndPoint as Integer)
}

void zwaveEvent(hubitat.zwave.commands.supervisionv1.SupervisionGet cmd, int ep) {
  def inner = cmd.encapsulatedCommand(commandClassVersions())
  if (inner) zwaveEvent(inner, ep)
  def report = zwave.supervisionV1.supervisionReport(sessionID: cmd.sessionID, reserved: 0, moreStatusUpdates: false,
                                                     status: 0xFF, duration: 0)
  String action = ep ? endpointCmd(report, ep) : zwaveSecureEncap(report)
  sendHubCommand(new hubitat.device.HubAction(action, hubitat.device.Protocol.ZWAVE))
}

void zwaveEvent(hubitat.zwave.commands.switchbinaryv1.SwitchBinaryReport cmd, int ep) {
  showSwitch(ep, cmd.value)
}

void zwaveEvent(hubitat.zwave.commands.basicv1.BasicReport cmd, int ep) {
  showSwitch(ep, cmd.value)
}

// An endpoint's report goes to its child; the root's is the two together, so the parent is worked out from the
// children instead.
private void showSwitch(int ep, value) {
  String now = ((value ?: 0) as Integer) > 0 ? "on" : "off"
  if (ep) {
    def child = getChildDevice(childId(ep))
    if (child) {
      if (txtEnable && child.currentValue("switch") != now) log.info "${child.displayName} is ${now}"
      child.parse([[name: "switch", value: now, descriptionText: "${child.displayName} is ${now}"]])
    }
    state["switch" + ep] = now
    String both = endpoints().any { state["switch" + it] == "on" } ? "on" : "off"
    sendEvent(name: "switch", value: both)
  } else if (endpoints().any { state["switch" + it] == null }) {
    // A root report alone says only whether any is on. Each endpoint reports its own after a change, so the endpoints
    // are asked only while one has never reported.
    runIn(1, "refresh")
  }
}

void zwaveEvent(hubitat.zwave.commands.meterv3.MeterReport cmd, int ep) {
  if (cmd.meterType != 1) return
  BigDecimal value = (cmd.scaledMeterValue as BigDecimal)
  Map event = null
  if (cmd.scale == 2) event = [name: "power", value: value.setScale(1, java.math.RoundingMode.HALF_UP), unit: "W"]
  if (cmd.scale == 0) event = [name: "energy", value: value.setScale(2, java.math.RoundingMode.HALF_UP), unit: "kWh"]
  if (!event) return
  if (ep) {
    getChildDevice(childId(ep))?.parse([event])
  } else {
    sendEvent(event)
  }
}

void zwaveEvent(hubitat.zwave.commands.notificationv3.NotificationReport cmd, int ep) {
  String what = null
  if (cmd.notificationType == 4 && cmd.event == 2) what = "overheat"
  if (cmd.notificationType == 8 && cmd.event == 6) what = "over-current"
  if (cmd.notificationType == 8 && cmd.event == 7) what = "over-voltage"
  if (what) {
    log.warn "${device.displayName}: ${what}${ep ? ' on O' + ep : ''}; the Shelly has turned its output off"
    sendEvent(name: "alarm", value: what + (ep ? " O" + ep : ""))
  } else if (cmd.event == 0) {
    sendEvent(name: "alarm", value: "clear")
  }
}

void zwaveEvent(hubitat.zwave.commands.configurationv1.ConfigurationReport cmd, int ep) {
  if (logEnable) log.debug "${device.displayName}: parameter ${cmd.parameterNumber} is ${cmd.scaledConfigurationValue}"
  if ((cmd.parameterNumber == 19 || cmd.parameterNumber == 21) && (cmd.scaledConfigurationValue as Integer) != safetySeconds()) {
    log.warn "${device.displayName}: the Shelly's safety off (parameter ${cmd.parameterNumber}) is " +
             "${cmd.scaledConfigurationValue} s, not ${safetySeconds()} s"
  }
}

void zwaveEvent(hubitat.zwave.Command cmd, int ep) {
  if (logEnable) log.debug "${device.displayName}: not used (endpoint ${ep}): ${cmd}"
}
