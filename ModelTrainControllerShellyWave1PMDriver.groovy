/**
 * Model Train Controller Shelly Wave 1PM - a Shelly Wave 1PM LR or 1PM Mini LR relay, with its power reading.
 *
 * Version 1.0. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("Add drivers for the following ... Shelly Wave 1PM Mini LR, Shelly Wave
 * 1PM LR"). The two have the same Z-Wave parameters and differ only in their product id and rating (8 A for the Mini,
 * 15 A for the 1PM), so one driver serves both. The device itself is a switch the Model Train Controller app can give
 * to a track or accessory as its Switch, Outlet or Relay.
 *
 * The device shows only what the Shelly reports, never what was asked of it. Configure writes an off into the Shelly
 * after Safety off hours (parameter 19, in seconds, at most 32535 s, so 9 hours is the longest), never an auto-on, and
 * off after a power cut, so the relay stops a train without the hub. Parameter 23 (normally open or closed) is never
 * sent: set wrong, off would power the train.
 *
 * Parameters from Shelly's documentation pages for the Wave 1PM US LR and 1PM Mini US LR (2026-12-28). Not yet run on
 * a real device.
 */
metadata {
  definition(name: "Model Train Controller Shelly Wave 1PM", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerShellyWave1PMDriver.groovy") {
    capability "Actuator"
    capability "Switch"
    capability "PowerMeter"
    capability "EnergyMeter"
    capability "Refresh"
    capability "Configuration"

    attribute "alarm", "string"

    command "resetEnergy"

    fingerprint mfr: "0460", prod: "0002", deviceId: "0084", deviceJoinName: "Shelly Wave 1PM LR"
    fingerprint mfr: "0460", prod: "0002", deviceId: "008F", deviceJoinName: "Shelly Wave 1PM Mini LR"
  }

  preferences {
    input name: "safetyHours", type: "number", title: "Safety off, hours (0 never)",
          description: "The Shelly turns itself off after this long on, with or without the hub. At most 9.",
          range: "0..9", defaultValue: 9
    input name: "param17", type: "enum", title: "17. After a power failure",
          options: ["1": "Off (best for trains)", "0": "As it was"], defaultValue: "1"
    input name: "param1", type: "enum", title: "1. SW input type",
          options: ["0": "Momentary push button", "1": "Toggle, closed is on", "2": "Toggle, any change"], defaultValue: "2"
    input name: "param36", type: "number", title: "36. Report power on a change of this many %, 0 never",
          range: "0..100", defaultValue: 50
    input name: "param39", type: "number", title: "39. Fewest seconds between power reports (0 off; under 30 can crowd the network)",
          range: "0..120", defaultValue: 30
    input name: "logEnable", type: "bool", title: "Debug logging, for 30 minutes", defaultValue: false
    input name: "txtEnable", type: "bool", title: "Log each on and off", defaultValue: true
  }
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
  List cmds = []
  cmds << setParam(19, 2, safetySeconds())
  cmds << setParam(20, 2, 0)      // auto-on: never
  cmds << setParam(25, 1, 0)      // the timers in seconds
  cmds << setParam(17, 1, (settings.param17 ?: "1") as Integer)
  cmds << setParam(1, 1, (settings.param1 ?: "2") as Integer)
  cmds << setParam(36, 1, (settings.param36 != null ? settings.param36 : 50) as Integer)
  cmds << setParam(39, 1, (settings.param39 != null ? settings.param39 : 30) as Integer)
  cmds << zwave.configurationV1.configurationGet(parameterNumber: 19)
  sendCommands(cmds, 300)
  runIn(5, "refresh")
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
  if (logEnable) log.debug "${device.displayName}: on"
  sendCommands([zwave.switchBinaryV1.switchBinarySet(switchValue: 0xFF)], 0)
  runIn(2, "refresh")
}

void off() {
  if (logEnable) log.debug "${device.displayName}: off"
  sendCommands([zwave.switchBinaryV1.switchBinarySet(switchValue: 0x00)], 0)
  runIn(2, "refresh")
}

void refresh() {
  sendCommands([zwave.switchBinaryV1.switchBinaryGet(), zwave.meterV3.meterGet(scale: 2), zwave.meterV3.meterGet(scale: 0)], 200)
}

void resetEnergy() {
  sendCommands([zwave.meterV3.meterReset(), zwave.meterV3.meterGet(scale: 0)], 500)
}

private void sendCommands(List cmds, int gap) {
  List actions = cmds.collect { zwaveSecureEncap(it) }
  sendHubCommand(new hubitat.device.HubMultiAction(gap > 0 ? delayBetween(actions, gap) : actions, hubitat.device.Protocol.ZWAVE))
}

// --- What the Shelly reports --------------------------------------------------------------------------------------

private Map commandClassVersions() {
  return [0x20: 1, 0x25: 1, 0x32: 3, 0x6C: 1, 0x70: 1, 0x71: 3, 0x86: 2]
}

void parse(String description) {
  def cmd = zwave.parse(description, commandClassVersions())
  if (cmd) {
    zwaveEvent(cmd)
  } else if (logEnable) {
    log.debug "${device.displayName}: could not read ${description}"
  }
}

void zwaveEvent(hubitat.zwave.commands.supervisionv1.SupervisionGet cmd) {
  def inner = cmd.encapsulatedCommand(commandClassVersions())
  if (inner) zwaveEvent(inner)
  def report = zwave.supervisionV1.supervisionReport(sessionID: cmd.sessionID, reserved: 0, moreStatusUpdates: false,
                                                     status: 0xFF, duration: 0)
  sendHubCommand(new hubitat.device.HubAction(zwaveSecureEncap(report), hubitat.device.Protocol.ZWAVE))
}

void zwaveEvent(hubitat.zwave.commands.switchbinaryv1.SwitchBinaryReport cmd) {
  showSwitch(cmd.value)
}

void zwaveEvent(hubitat.zwave.commands.basicv1.BasicReport cmd) {
  showSwitch(cmd.value)
}

private void showSwitch(value) {
  String now = ((value ?: 0) as Integer) > 0 ? "on" : "off"
  if (txtEnable && device.currentValue("switch") != now) log.info "${device.displayName} is ${now}"
  sendEvent(name: "switch", value: now, descriptionText: "${device.displayName} is ${now}")
}

void zwaveEvent(hubitat.zwave.commands.meterv3.MeterReport cmd) {
  if (cmd.meterType != 1) return
  BigDecimal value = (cmd.scaledMeterValue as BigDecimal)
  if (cmd.scale == 2) {
    sendEvent(name: "power", value: value.setScale(1, java.math.RoundingMode.HALF_UP), unit: "W")
  } else if (cmd.scale == 0) {
    sendEvent(name: "energy", value: value.setScale(2, java.math.RoundingMode.HALF_UP), unit: "kWh")
  }
}

// The Shelly's own protections, which turn the output off. Each is cleared by power or a press, not by this driver.
void zwaveEvent(hubitat.zwave.commands.notificationv3.NotificationReport cmd) {
  String what = null
  if (cmd.notificationType == 4 && cmd.event == 2) what = "overheat"
  if (cmd.notificationType == 8 && cmd.event == 6) what = "over-current"
  if (cmd.notificationType == 8 && cmd.event == 7) what = "over-voltage"
  if (what) {
    log.warn "${device.displayName}: ${what}; the Shelly has turned its output off"
    sendEvent(name: "alarm", value: what)
  } else if (cmd.event == 0) {
    sendEvent(name: "alarm", value: "clear")
  }
}

void zwaveEvent(hubitat.zwave.commands.configurationv1.ConfigurationReport cmd) {
  if (logEnable) log.debug "${device.displayName}: parameter ${cmd.parameterNumber} is ${cmd.scaledConfigurationValue}"
  if (cmd.parameterNumber == 19 && (cmd.scaledConfigurationValue as Integer) != safetySeconds()) {
    log.warn "${device.displayName}: the Shelly's safety off is ${cmd.scaledConfigurationValue} s, not ${safetySeconds()} s"
  }
}

void zwaveEvent(hubitat.zwave.Command cmd) {
  if (logEnable) log.debug "${device.displayName}: not used: ${cmd}"
}
