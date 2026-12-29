/**
 * Model Train Controller Shelly Wave i4 DC - a Shelly Wave i4 DC LR's four inputs as contact sensors for the trains.
 *
 * Version 1.0. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("Add drivers for the following ... Shelly Wave i4 DC LR"). The i4 DC runs on
 * 5 to 24 V DC and has four inputs, SW1 to SW4, which are Z-Wave endpoints 2 to 5. Each becomes a Generic Component
 * Contact Sensor child, closed while its input is on, named after this device with " - Input n" until renamed, so a
 * reed switch or track contact on it can be picked under Sensors in the Model Train Controller app.
 *
 * For that the inputs must be in switch mode, parameters 1 to 4 at 1 (closed is on), which Configure sets unless an
 * input is changed to push button here. Shelly's own default is push button, which sends presses (buttons 1 to 4 on
 * this device, through Central Scene) and no lasting state. A child shows only what the i4 reports.
 *
 * Parameters from Shelly's documentation page for the Wave i4 DC US LR (2026-12-28). Not yet run on a real device.
 */
metadata {
  definition(name: "Model Train Controller Shelly Wave i4 DC", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerShellyWaveI4DCDriver.groovy") {
    capability "Sensor"
    capability "PushableButton"
    capability "HoldableButton"
    capability "ReleasableButton"
    capability "DoubleTapableButton"
    capability "Refresh"
    capability "Configuration"

    attribute "alarm", "string"

    command "recreateChannels"

    fingerprint mfr: "0460", prod: "0009", deviceId: "0082", deviceJoinName: "Shelly Wave i4 DC LR"
  }

  preferences {
    (1..4).each { n ->
      input name: "param" + n, type: "enum", title: "${n}. SW${n} input",
            options: ["1": "Switch, closed is on (a sensor)", "2": "Switch, any change", "0": "Push button (presses only)"],
            defaultValue: "1"
    }
    input name: "param105", type: "number", title: "105. LED brightness, %", range: "0..100", defaultValue: 100
    input name: "logEnable", type: "bool", title: "Debug logging, for 30 minutes", defaultValue: false
    input name: "txtEnable", type: "bool", title: "Log each input's change", defaultValue: true
  }
}

// Inputs 1 to 4 are endpoints 2 to 5; endpoint 1 mirrors the root.
private int endpointOf(int input) {
  return input + 1
}

private String childId(int input) {
  return device.deviceNetworkId + "-SW" + input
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
  sendEvent(name: "numberOfButtons", value: 4)
  createChannels()
  List cmds = []
  cmds << zwave.associationV2.associationRemove(groupingIdentifier: 1, nodeId: [zwaveHubNodeId])
  cmds << zwave.multiChannelAssociationV3.multiChannelAssociationSet(groupingIdentifier: 1,
            multiChannelNodeIds: [[nodeId: zwaveHubNodeId, bitAddress: 0, endPointId: 0]])
  (1..4).each { n ->
    cmds << zwave.configurationV1.configurationSet(parameterNumber: n, size: 1,
                                                   scaledConfigurationValue: (settings["param" + n] ?: "1") as Integer)
  }
  int led = (settings.param105 != null ? settings.param105 : 100) as Integer
  cmds << zwave.configurationV1.configurationSet(parameterNumber: 105, size: 1, scaledConfigurationValue: led)
  sendCommands(cmds.collect { zwaveSecureEncap(it) }, 300)
  runIn(5, "refresh")
}

// Not components: the Model Train Controller app must be able to pick each input as a sensor.
private void createChannels() {
  (1..4).each { n ->
    if (!getChildDevice(childId(n))) {
      String label = device.displayName + " - Input " + n
      try {
        addChildDevice("hubitat", "Generic Component Contact Sensor", childId(n), [name: label, label: label, isComponent: false])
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

void refresh() {
  sendCommands((1..4).collect { n -> endpointCmd(zwave.switchBinaryV1.switchBinaryGet(), endpointOf(n)) }, 200)
}

void componentRefresh(cd) {
  refresh()
}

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

// --- What the i4 reports ------------------------------------------------------------------------------------------

private Map commandClassVersions() {
  return [0x20: 1, 0x25: 1, 0x5B: 3, 0x60: 3, 0x6C: 1, 0x70: 1, 0x71: 3, 0x86: 2, 0x8E: 3]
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
  showInput(ep, cmd.value)
}

void zwaveEvent(hubitat.zwave.commands.basicv1.BasicReport cmd, int ep) {
  showInput(ep, cmd.value)
}

// Only endpoints 2 to 5 are inputs; a report from the root or its mirror says nothing about which.
private void showInput(int ep, value) {
  int input = ep - 1
  if (input < 1 || input > 4) return
  def child = getChildDevice(childId(input))
  if (!child) return
  String now = ((value ?: 0) as Integer) > 0 ? "closed" : "open"
  if (txtEnable && child.currentValue("contact") != now) log.info "${child.displayName} is ${now}"
  child.parse([[name: "contact", value: now, descriptionText: "${child.displayName} is ${now}"]])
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

void zwaveEvent(hubitat.zwave.commands.notificationv3.NotificationReport cmd, int ep) {
  if (cmd.notificationType == 4 && cmd.event == 2) {
    log.warn "${device.displayName}: overheat"
    sendEvent(name: "alarm", value: "overheat")
  } else if (cmd.event == 0) {
    sendEvent(name: "alarm", value: "clear")
  }
}

void zwaveEvent(hubitat.zwave.commands.configurationv1.ConfigurationReport cmd, int ep) {
  if (logEnable) log.debug "${device.displayName}: parameter ${cmd.parameterNumber} is ${cmd.scaledConfigurationValue}"
}

void zwaveEvent(hubitat.zwave.Command cmd, int ep) {
  if (logEnable) log.debug "${device.displayName}: not used (endpoint ${ep}): ${cmd}"
}
