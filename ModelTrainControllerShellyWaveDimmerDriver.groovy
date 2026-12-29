/**
 * Model Train Controller Shelly Wave Dimmer - a Shelly Wave Dimmer LR, for the layout's lighting.
 *
 * Version 1.0. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("Add drivers for the following ... Shelly Wave Dimmer LR"). It is a 120 V AC
 * trailing-edge lamp dimmer, 200 W at most, and Shelly lists only lamp loads for it, so it is for lighting, never a
 * train: documents/Shelly-Wave-Dimmer-Layout-Lighting-Wiring.png has it dimming 12 V lamps through a Class 2 transformer
 * (2026-12-28, the owner's choice). In the Model Train Controller app it is an accessory with Control Type Dimmer.
 *
 * The device is the dimmer itself. Its two inputs, SW1 and SW2, are endpoints 2 and 3, reported as input1 and input2
 * while detached, and its Central Scene presses as buttons 1 and 2. A level shows only what the Shelly reports.
 * Configure writes an off into the Shelly after Safety off hours (parameter 19, in seconds, at most 32535 s), never an
 * auto-on, and off after a power cut. Calibrate runs the Shelly's own calibration (parameter 78), to do once with the
 * lamps connected.
 *
 * Parameters from Shelly's documentation page for the Wave Dimmer US LR (2026-12-28). Shelly gives no scene numbers for
 * the Dimmer, so the presses are taken as the i4's are, the scene number being the input. Not yet run on a real device.
 */
metadata {
  definition(name: "Model Train Controller Shelly Wave Dimmer", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerShellyWaveDimmerDriver.groovy") {
    capability "Actuator"
    capability "Switch"
    capability "SwitchLevel"
    capability "PowerMeter"
    capability "EnergyMeter"
    capability "PushableButton"
    capability "HoldableButton"
    capability "ReleasableButton"
    capability "DoubleTapableButton"
    capability "Refresh"
    capability "Configuration"

    attribute "alarm", "string"
    attribute "calibration", "string"
    attribute "input1", "enum", ["on", "off"]
    attribute "input2", "enum", ["on", "off"]

    command "calibrate"
    command "resetEnergy"

    fingerprint mfr: "0460", prod: "0001", deviceId: "0083", deviceJoinName: "Shelly Wave Dimmer LR"
  }

  preferences {
    input name: "safetyHours", type: "number", title: "Safety off, hours (0 never)",
          description: "The Shelly turns the lamps off after this long on, with or without the hub. At most 9.",
          range: "0..9", defaultValue: 9
    input name: "param17", type: "enum", title: "17. After a power failure",
          options: ["1": "Off", "0": "As it was"], defaultValue: "1"
    input name: "param1", type: "enum", title: "1. SW1 input type",
          options: ["0": "Momentary push button", "1": "Toggle, closed is on", "2": "Toggle, any change"], defaultValue: "0"
    input name: "param123", type: "number", title: "123. Lowest level, %", range: "0..98", defaultValue: 15
    input name: "param121", type: "number", title: "121. Highest level, %", range: "1..99", defaultValue: 99
    input name: "param125", type: "number", title: "125. Fade on and off, seconds", range: "1..10", defaultValue: 3
    input name: "param36", type: "number", title: "36. Report power on a change of this many %, 0 never",
          range: "0..100", defaultValue: 10
    input name: "param39", type: "number", title: "39. Fewest seconds between power reports (under 30 can crowd the network)",
          range: "0..120", defaultValue: 30
    input name: "logEnable", type: "bool", title: "Debug logging, for 30 minutes", defaultValue: false
    input name: "txtEnable", type: "bool", title: "Log each change", defaultValue: true
  }
}

// --- Lifecycle ----------------------------------------------------------------------------------------------------

void installed() {
  log.info "${device.displayName}: installed"
  sendEvent(name: "numberOfButtons", value: 2)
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
  sendEvent(name: "numberOfButtons", value: 2)
  List cmds = []
  cmds << zwave.associationV2.associationRemove(groupingIdentifier: 1, nodeId: [zwaveHubNodeId])
  cmds << zwave.multiChannelAssociationV3.multiChannelAssociationSet(groupingIdentifier: 1,
            multiChannelNodeIds: [[nodeId: zwaveHubNodeId, bitAddress: 0, endPointId: 0]])
  cmds << setParam(19, 2, safetySeconds())
  cmds << setParam(20, 2, 0)      // auto-on: never
  cmds << setParam(25, 1, 0)      // the timers in seconds
  cmds << setParam(17, 1, (settings.param17 ?: "1") as Integer)
  cmds << setParam(1, 1, (settings.param1 ?: "0") as Integer)
  cmds << setParam(123, 1, number("param123", 15))
  cmds << setParam(121, 1, number("param121", 99))
  cmds << setParam(125, 1, number("param125", 3))
  cmds << setParam(36, 1, number("param36", 10))
  cmds << setParam(39, 1, number("param39", 30))
  cmds << zwave.configurationV1.configurationGet(parameterNumber: 19)
  cmds << zwave.configurationV1.configurationGet(parameterNumber: 78)
  sendCommands(cmds.collect { zwaveSecureEncap(it) }, 300)
  runIn(6, "refresh")
}

private int number(String name, int otherwise) {
  return (settings[name] != null ? settings[name] : otherwise) as Integer
}

private int safetySeconds() {
  int hours = (settings.safetyHours != null ? settings.safetyHours : 9) as Integer
  return Math.min(Math.max(hours, 0) * 3600, 32535)
}

private def setParam(int number, int size, int value) {
  return zwave.configurationV1.configurationSet(parameterNumber: number, size: size, scaledConfigurationValue: value)
}

// --- Commands -----------------------------------------------------------------------------------------------------

void on() {
  sendCommands([zwaveSecureEncap(zwave.switchMultilevelV2.switchMultilevelSet(value: 0xFF, dimmingDuration: 1))], 0)
  runIn(4, "refresh")
}

void off() {
  sendCommands([zwaveSecureEncap(zwave.switchMultilevelV2.switchMultilevelSet(value: 0, dimmingDuration: 1))], 0)
  runIn(4, "refresh")
}

void setLevel(level, duration = null) {
  int wanted = Math.max(0, Math.min(99, (level ?: 0) as Integer))
  int seconds = duration != null ? Math.max(0, Math.min(127, duration as Integer)) : 1
  sendCommands([zwaveSecureEncap(zwave.switchMultilevelV2.switchMultilevelSet(value: wanted, dimmingDuration: seconds))], 0)
  runIn(seconds + 3, "refresh")
}

void refresh() {
  List cmds = [zwaveSecureEncap(zwave.switchMultilevelV2.switchMultilevelGet()),
               zwaveSecureEncap(zwave.meterV3.meterGet(scale: 2)),
               zwaveSecureEncap(zwave.meterV3.meterGet(scale: 0))]
  [2, 3].each { ep -> cmds << endpointCmd(zwave.switchBinaryV1.switchBinaryGet(), ep) }
  sendCommands(cmds, 200)
}

void calibrate() {
  log.info "${device.displayName}: calibrating; the lamps may flash for a moment"
  sendCommands([zwaveSecureEncap(setParam(78, 1, 1))], 0)
  runIn(30, "readCalibration")
}

void readCalibration() {
  sendCommands([zwaveSecureEncap(zwave.configurationV1.configurationGet(parameterNumber: 78))], 0)
}

void resetEnergy() {
  sendCommands([zwaveSecureEncap(zwave.meterV3.meterReset())], 0)
  runIn(2, "refresh")
}

// Presses from the dashboard, for rules that use the buttons.
void push(button) { buttonEvent("pushed", button as Integer, "digital") }
void hold(button) { buttonEvent("held", button as Integer, "digital") }
void release(button) { buttonEvent("released", button as Integer, "digital") }
void doubleTap(button) { buttonEvent("doubleTapped", button as Integer, "digital") }

private void buttonEvent(String name, int button, String type) {
  sendEvent(name: name, value: button, isStateChange: true, type: type, descriptionText: "${device.displayName} button ${button} ${name}")
}

private String endpointCmd(cmd, int ep) {
  return zwaveSecureEncap(zwave.multiChannelV3.multiChannelCmdEncap(sourceEndPoint: 0, destinationEndPoint: ep).encapsulate(cmd))
}

private void sendCommands(List actions, int gap) {
  sendHubCommand(new hubitat.device.HubMultiAction(gap > 0 ? delayBetween(actions, gap) : actions, hubitat.device.Protocol.ZWAVE))
}

// --- What the Shelly reports --------------------------------------------------------------------------------------

private Map commandClassVersions() {
  return [0x20: 1, 0x25: 1, 0x26: 2, 0x32: 3, 0x5B: 3, 0x60: 3, 0x6C: 1, 0x70: 1, 0x71: 3, 0x86: 2, 0x8E: 3]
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

// The root and endpoint 1 are both the dimmer.
void zwaveEvent(hubitat.zwave.commands.switchmultilevelv2.SwitchMultilevelReport cmd, int ep) {
  if (ep <= 1) showLevel(cmd.value)
}

void zwaveEvent(hubitat.zwave.commands.basicv1.BasicReport cmd, int ep) {
  if (ep <= 1) showLevel(cmd.value)
  else showInput(ep, cmd.value)
}

// Endpoints 2 and 3 are the SW1 and SW2 inputs.
void zwaveEvent(hubitat.zwave.commands.switchbinaryv1.SwitchBinaryReport cmd, int ep) {
  if (ep >= 2) showInput(ep, cmd.value)
}

private void showLevel(value) {
  int level = (value ?: 0) as Integer
  String now = level > 0 ? "on" : "off"
  if (txtEnable && device.currentValue("switch") != now) log.info "${device.displayName} is ${now}"
  sendEvent(name: "switch", value: now, descriptionText: "${device.displayName} is ${now}")
  if (level > 0) sendEvent(name: "level", value: level >= 99 ? 100 : level, unit: "%")
}

private void showInput(int ep, value) {
  String now = ((value ?: 0) as Integer) > 0 ? "on" : "off"
  sendEvent(name: "input" + (ep - 1), value: now)
}

void zwaveEvent(hubitat.zwave.commands.centralscenev3.CentralSceneNotification cmd, int ep) {
  int button = cmd.sceneNumber as Integer
  switch (cmd.keyAttributes as Integer) {
    case 0: buttonEvent("pushed", button, "physical"); break
    case 1: buttonEvent("released", button, "physical"); break
    case 2: buttonEvent("held", button, "physical"); break
    case 3: buttonEvent("doubleTapped", button, "physical"); break
    default: if (logEnable) log.debug "${device.displayName}: scene ${button}, key ${cmd.keyAttributes}"
  }
}

void zwaveEvent(hubitat.zwave.commands.meterv3.MeterReport cmd, int ep) {
  if (cmd.meterType != 1) return
  BigDecimal value = (cmd.scaledMeterValue as BigDecimal)
  if (cmd.scale == 2) sendEvent(name: "power", value: value.setScale(1, java.math.RoundingMode.HALF_UP), unit: "W")
  if (cmd.scale == 0) sendEvent(name: "energy", value: value.setScale(2, java.math.RoundingMode.HALF_UP), unit: "kWh")
}

void zwaveEvent(hubitat.zwave.commands.notificationv3.NotificationReport cmd, int ep) {
  String what = null
  if (cmd.notificationType == 4 && cmd.event == 2) what = "overheat"
  if (cmd.notificationType == 8 && cmd.event == 6) what = "over-current"
  if (cmd.notificationType == 8 && cmd.event == 7) what = "over-voltage"
  if (what) {
    log.warn "${device.displayName}: ${what}; the Shelly has turned the lamps off"
    sendEvent(name: "alarm", value: what)
  } else if (cmd.event == 0) {
    sendEvent(name: "alarm", value: "clear")
  }
}

void zwaveEvent(hubitat.zwave.commands.configurationv1.ConfigurationReport cmd, int ep) {
  int value = cmd.scaledConfigurationValue as Integer
  if (logEnable) log.debug "${device.displayName}: parameter ${cmd.parameterNumber} is ${value}"
  if (cmd.parameterNumber == 19 && value != safetySeconds()) {
    log.warn "${device.displayName}: the Shelly's safety off is ${value} s, not ${safetySeconds()} s"
  }
  if (cmd.parameterNumber == 78) {
    String result = [2: "calibrated", 3: "not calibrated", 4: "calibration failed"][value] ?: "calibrating"
    sendEvent(name: "calibration", value: result)
    if (value == 4) log.warn "${device.displayName}: calibration failed; check the lamps are connected and run it again"
  }
}

void zwaveEvent(hubitat.zwave.Command cmd, int ep) {
  if (logEnable) log.debug "${device.displayName}: not used (endpoint ${ep}): ${cmd}"
}
