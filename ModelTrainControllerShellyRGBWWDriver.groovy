/**
 * Model Train Controller Shelly RGBWW - a Shelly Pro RGBWW PM as five separate dimmers, one train to an output.
 *
 * Version 1.3. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("write the Shelly RGBWW driver"), for DC tracks on a Shelly Pro RGBWW PM in
 * its Lights x5 profile ("light" in Shelly's API), which runs each of its five outputs as a dimmer of its own. It talks
 * to the Shelly over the local network with Shelly's Gen2 RPC calls (http://<address>/rpc/...): no cloud and no Matter,
 * by the owner's choice. Each output gets a child dimmer, as the ZEN56 driver's channels do, for the app to pick as a
 * Motor Controller track.
 *
 * A child shows what the Shelly reports, never what was asked of it: the app tells a stuck train by the child's state.
 * The Shelly is read back after every command and polled on a schedule, and marked offline when it stops answering.
 *
 * Every output is also set to turn itself off after the Safety off time (the Light component's auto_off), kept in the
 * Shelly itself, so a train stops even when the hub or the network does not: that off does not depend on the hub's.
 * After a power cut every output starts off (initial_state "off").
 *
 * Each output's current, as the Shelly measures it, is shown on this device (1.1, 2026-12-28, the owner's request "add
 * the track current to the Shelly driver"): Current 1 to Current 5 in amps, Track Currents naming each track, and the
 * total as amperage. Each output's own current is on its output device too (1.2, 2026-12-28: "I want the current on the
 * Motor Control - Track n tiles"), which needed a driver of the app's own, Model Train Controller Channel, in place of
 * the hub's Generic Component Dimmer: that one keeps only switch and level.
 *
 * An output that is off shows level 0 (1.3, 2026-12-31). It kept its last level until then, as the hub's own dimmers do,
 * and the owner, with every output off, read 100% on each and saw a level of 0 go back to 100. The level to come back on
 * at is kept here instead (lastLevel).
 *
 * First run on the owner's Shelly 2026-12-31; its outputs are not yet confirmed with a meter. Before any train goes on, check each output with a meter. The Shelly's own
 * password (authentication) must be off: this driver does not sign in.
 */
import groovy.json.JsonOutput

metadata {
  definition(name: "Model Train Controller Shelly RGBWW", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerShellyRGBWWDriver.groovy") {
    capability "Actuator"
    capability "Switch"
    capability "SwitchLevel"
    capability "PowerMeter"
    capability "CurrentMeter"
    capability "VoltageMeasurement"
    capability "Refresh"
    capability "Configuration"

    attribute "healthStatus", "enum", ["online", "offline", "unknown"]
    attribute "profile", "string"
    attribute "current1", "number"
    attribute "current2", "number"
    attribute "current3", "number"
    attribute "current4", "number"
    attribute "current5", "number"
    attribute "trackCurrents", "string"

    command "allChannelsOff"
    command "recreateChannels"
    command "useFiveLightsProfile"
  }

  preferences {
    input name: "ipAddress", type: "text", title: "Shelly's IP address",
          description: "As shown in the Shelly's own web page or your router, such as 192.168.1.50. Give it a fixed address in the router.",
          required: true
    input name: "firstTrack", type: "number", title: "First track number",
          description: "The output devices are Motor Control - Track this number to this number + 4. Use 6 on a second Shelly.",
          range: "1..995", defaultValue: 1
    input name: "safetyOffHours", type: "decimal", title: "Safety off: each output turns itself off after this many hours on (0 never)",
          description: "Kept in the Shelly, so it works without the hub. Keep it at or above the app's longest-run limit, 12 hours unless changed.",
          range: "0..168", defaultValue: 12
    input name: "pollSeconds", type: "enum", title: "Read the Shelly every",
          options: ["5": "5 seconds", "10": "10 seconds", "15": "15 seconds", "30": "30 seconds", "60": "minute"],
          defaultValue: "10"
    input name: "hfMode", type: "bool", title: "High-frequency PWM (less motor whine; try it on one track first)",
          defaultValue: false
    input name: "logEnable", type: "bool", title: "Debug logging, for 30 minutes", defaultValue: false
    input name: "txtEnable", type: "bool", title: "Log each output's changes", defaultValue: true
  }
}

// The five outputs of the Lights x5 profile, light:0 to light:4 in Shelly's API.
private List channelIds() {
  return [0, 1, 2, 3, 4]
}

private String childDni(int ch) {
  return device.deviceNetworkId + "-" + ch
}

// Named as the ZEN56 driver's are (the owner's pattern, 2026-12-20), numbered on from First track number.
private String channelLabel(int ch) {
  return "Motor Control - Track " + trackNumber(ch)
}

private int trackNumber(int ch) {
  return ((settings.firstTrack ?: 1) as Integer) + ch
}

// A label this driver gave is brought up to date when First track number changes. One the owner typed is kept.
private boolean givenLabel(String label) {
  return label == null || label ==~ /Motor Control - Track \d+/
}

private String address() {
  String ip = (settings.ipAddress ?: "").trim()
  ip = ip.replaceFirst(/^https?:\/\//, "")
  return ip.replaceAll(/\/+$/, "")
}

// --- Lifecycle ----------------------------------------------------------------------------------------------------

void installed() {
  log.info "${device.displayName}: installed"
  sendEvent(name: "healthStatus", value: "unknown")
  configure()
}

void updated() {
  log.info "${device.displayName}: preferences saved"
  if (logEnable) runIn(1800, "logsOff")
  configure()
}

// Leave the trains off when the driver is taken away.
void uninstalled() {
  allChannelsOff()
}

void logsOff() {
  device.updateSetting("logEnable", [value: "false", type: "bool"])
  log.info "${device.displayName}: debug logging turned off"
}

// Makes the output devices, writes the safety settings into each output, and starts reading the Shelly.
void configure() {
  unschedule("poll")
  createChannels()
  renameChannels(false)
  if (!address()) {
    log.warn "${device.displayName}: set the Shelly's IP address in Preferences and save"
    return
  }
  state.misses = 0
  rpc("Shelly.GetDeviceInfo", [:], "deviceInfoReply")
  // The safety settings go on their own, so that a setting this Shelly might refuse cannot take the safety off with it.
  channelIds().each { ch ->
    rpc("Light.SetConfig", [id: ch, config: JsonOutput.toJson(safetyConfig())], "safetyReply", [channel: ch])
    rpc("Light.SetConfig", [id: ch, config: JsonOutput.toJson([transition_duration: 0])], "settingReply",
        [channel: ch, what: "instant changes"])
  }
  rpc("ProRGBWWPM.SetConfig", [config: JsonOutput.toJson([hf_mode: settings.hfMode ? true : false])], "settingReply",
      [what: "high-frequency PWM"])
  schedule(pollCron(), "poll")
  runIn(2, "refresh")
}

private Map safetyConfig() {
  BigDecimal hours = (settings.safetyOffHours != null ? settings.safetyOffHours : 12) as BigDecimal
  int seconds = wholeNumber(hours * 3600)
  Map config = [initial_state: "off", auto_on: false, auto_off: seconds > 0]
  if (seconds > 0) config.auto_off_delay = seconds
  return config
}

private String pollCron() {
  int seconds = ((settings.pollSeconds ?: "10") as Integer)
  return seconds >= 60 ? "0 * * ? * *" : "*/${seconds} * * ? * *"
}

// Model Train Controller Channel (2026-12-28), so each output can show its current; the hub's own Generic Component
// Dimmer, as 1.0 and 1.1 used, if that driver is not installed. Not components: the Model Train Controller app must be
// able to pick each one as a track's device.
private void createChannels() {
  channelIds().each { ch ->
    if (!getChildDevice(childDni(ch))) {
      String label = channelLabel(ch)
      try {
        addChildDevice("modelTrainController", "Model Train Controller Channel", childDni(ch),
                       [name: label, label: label, isComponent: false])
        log.info "${device.displayName}: created ${label}"
      } catch (Exception e) {
        log.warn "${device.displayName}: Model Train Controller Channel is not installed, so ${label} cannot show its current: ${e.message}"
        try {
          addChildDevice("hubitat", "Generic Component Dimmer", childDni(ch), [name: label, label: label, isComponent: false])
          log.info "${device.displayName}: created ${label}"
        } catch (Exception again) {
          log.error "${device.displayName}: could not create ${label}: ${again.message}"
        }
      }
    }
  }
}

// Makes any that are missing and gives all five their names again. One made by 1.0 or 1.1 on Generic Component Dimmer
// is made again on Model Train Controller Channel, so it shows its current; a track that used it must then be given
// the new one in the app.
void recreateChannels() {
  channelIds().each { ch ->
    def child = getChildDevice(childDni(ch))
    if (child && child.typeName == "Generic Component Dimmer") {
      try {
        deleteChildDevice(childDni(ch))
        log.warn "${device.displayName}: remaking ${child.label} so it shows its current; give it to its track again in the app"
      } catch (Exception e) {
        log.error "${device.displayName}: could not remake ${child.label}: ${e.message}"
      }
    }
  }
  createChannels()
  renameChannels(true)
  refresh()
}

private void renameChannels(boolean all) {
  channelIds().each { ch ->
    def child = getChildDevice(childDni(ch))
    if (child && child.label != channelLabel(ch) && (all || givenLabel(child.label))) {
      log.info "${device.displayName}: renaming ${child.label} to ${channelLabel(ch)}"
      child.setLabel(channelLabel(ch))
      child.setName(channelLabel(ch))
    }
  }
}

// Puts the Shelly in its Lights x5 profile. The Shelly restarts, and Shelly says a profile change deletes its own
// webhooks and schedules; the safety settings are written again once it is back.
void useFiveLightsProfile() {
  log.warn "${device.displayName}: setting the Lights x5 profile; the Shelly restarts, and its own webhooks and schedules are deleted"
  rpc("Shelly.SetProfile", [name: "light"], "settingReply", [what: "the Lights x5 profile"])
  runIn(30, "configure")
}

// --- The parent's own commands ------------------------------------------------------------------------------------

// The parent is all five together. The trains each have a child; these are for turning everything at once.
void on() {
  channelIds().each { ch -> sendChannel(ch, lastLevel(ch), 1) }
}

void off() {
  allChannelsOff()
}

// Each output on its own, so one that fails does not stop the rest.
void allChannelsOff() {
  channelIds().each { ch -> sendChannel(ch, 0, 1) }
}

void setLevel(level, duration = null) {
  int wanted = percent(level)
  channelIds().each { ch ->
    if (wanted > 0) state["last" + ch] = wanted
    sendChannel(ch, wanted, 1)
  }
}

void refresh() {
  rpc("Shelly.GetStatus", [:], "statusReply")
}

void poll() {
  refresh()
}

// --- What the children ask --------------------------------------------------------------------------------------

void componentOn(cd) {
  Integer ch = channelOf(cd)
  if (ch == null) return
  sendChannel(ch, lastLevel(ch), 1)
}

void componentOff(cd) {
  Integer ch = channelOf(cd)
  if (ch == null) return
  sendChannel(ch, 0, 1)
}

void componentSetLevel(cd, level, duration = null) {
  Integer ch = channelOf(cd)
  if (ch == null) return
  int wanted = percent(level)
  if (wanted > 0) state["last" + ch] = wanted
  sendChannel(ch, wanted, 1)
}

void componentRefresh(cd) {
  refresh()
}

// A train's speed is set, not ramped from a button held down.
void componentStartLevelChange(cd, direction) {
  log.warn "${cd.displayName}: Start Level Change is not used on a train output"
}

void componentStopLevelChange(cd) {
}

private Integer channelOf(cd) {
  String dni = cd.deviceNetworkId
  return channelIds().find { dni == childDni(it as Integer) } as Integer
}

// Rounded to a whole number. BigDecimal throughout, as Math.round cannot choose between float and double for one.
private int wholeNumber(value) {
  return ((value ?: 0) as BigDecimal).setScale(0, java.math.RoundingMode.HALF_UP).intValue()
}

private int lastLevel(int ch) {
  return (state["last" + ch] ?: 100) as Integer
}

private int percent(value) {
  int level = wholeNumber(value)
  return level < 0 ? 0 : (level > 100 ? 100 : level)
}

// One output to a level, 0 being off. Read back a second later and again after five, so the child shows what the
// Shelly has rather than what was asked.
private void sendChannel(int ch, int level, int attempt) {
  Map params = level > 0 ? [id: ch, on: true, brightness: level] : [id: ch, on: false]
  if (logEnable) log.debug "${device.displayName}: ${channelLabel(ch)} to ${level > 0 ? level + '%' : 'off'}"
  rpc("Light.Set", params, "commandReply", [channel: ch, level: level, attempt: attempt])
  runIn(1, "refresh")
  runIn(5, "refreshAgain")
}

void refreshAgain() {
  refresh()
}

// An off that failed is sent once more. An on that failed is not: by then the owner or the app may want it off.
void retryOff(Map data) {
  sendChannel(data.channel as Integer, 0, 2)
}

// --- Talking to the Shelly ----------------------------------------------------------------------------------------

private void rpc(String method, Map params, String callback, Map data = [:]) {
  String ip = address()
  if (!ip) return
  Map query = [:]
  params.each { k, v -> query[k] = v as String }
  Map request = [uri: "http://" + ip, path: "/rpc/" + method, query: query, timeout: 5]
  Map passed = [:] + data
  passed.method = method
  try {
    asynchttpGet(callback, request, passed)
  } catch (Exception e) {
    log.error "${device.displayName}: could not send ${method}: ${e.message}"
  }
}

// The reply's JSON, or null after logging why there is none.
private def replyJson(resp, Map data, boolean quiet = false) {
  if (resp.hasError()) {
    int status = (resp.getStatus() ?: 0) as Integer
    String why = status == 401 ? "the Shelly asks for a password; turn its authentication off" :
                 "${status ?: 'no answer'} ${resp.getErrorMessage() ?: ''} ${errorBody(resp)}".trim()
    if (!quiet) log.error "${device.displayName}: ${data.method} failed: ${why}"
    return null
  }
  try {
    return resp.getJson()
  } catch (Exception e) {
    return null
  }
}

private String errorBody(resp) {
  try {
    return resp.getErrorData() ?: ""
  } catch (Exception e) {
    return ""
  }
}

void commandReply(resp, Map data) {
  if (resp.hasError()) {
    replyJson(resp, data)
    int ch = data.channel as Integer
    if ((data.level as Integer) == 0 && (data.attempt as Integer) < 2) {
      log.warn "${device.displayName}: sending ${channelLabel(ch)} off again"
      runIn(2, "retryOff", [overwrite: false, data: [channel: ch]])
    }
  }
}

void safetyReply(resp, Map data) {
  int ch = data.channel as Integer
  if (resp.hasError()) {
    replyJson(resp, data)
    log.warn "${device.displayName}: the safety off and start-up off are NOT set on ${channelLabel(ch)}; press Configure"
  } else if (logEnable) {
    log.debug "${device.displayName}: safety settings written to ${channelLabel(ch)}"
  }
}

void settingReply(resp, Map data) {
  if (resp.hasError()) {
    replyJson(resp, data)
    log.warn "${device.displayName}: could not set ${data.what}"
  } else if (logEnable) {
    log.debug "${device.displayName}: set ${data.what}"
  }
}

void deviceInfoReply(resp, Map data) {
  def info = replyJson(resp, data)
  if (info == null) return
  String profile = info.profile as String
  sendEvent(name: "profile", value: profile ?: "unknown")
  if (profile != "light") {
    log.warn "${device.displayName}: the Shelly is in the ${profile} profile, not Lights x5; press Use Five Lights Profile"
  }
  if (info.auth_en) log.warn "${device.displayName}: the Shelly's authentication is on; turn it off, as this driver does not sign in"
  log.info "${device.displayName}: ${info.model ?: 'Shelly'}, firmware ${info.ver ?: 'unknown'}, profile ${profile}"
}

void statusReply(resp, Map data) {
  def status = replyJson(resp, data, true)
  if (status == null) {
    missed(resp)
    return
  }
  answered()
  boolean anyOn = false
  int top = 0
  BigDecimal power = 0
  BigDecimal amps = 0
  BigDecimal volts = null
  List perTrack = []
  boolean anyMissing = false
  channelIds().each { ch ->
    def light = status["light:" + ch]
    if (light == null) {
      anyMissing = true
      return
    }
    int level = wholeNumber(light.brightness)
    boolean on = light.output == true && level > 0
    if (on) {
      anyOn = true
      if (level > top) top = level
    }
    if (light.apower != null) power += (light.apower as BigDecimal)
    BigDecimal a = null
    if (light.current != null) {
      a = (light.current as BigDecimal).setScale(2, java.math.RoundingMode.HALF_UP)
      amps += a
      sendEvent(name: "current" + (ch + 1), value: a, unit: "A")
      perTrack << "Track ${trackNumber(ch)}: ${a} A"
    }
    if (volts == null && light.voltage != null) volts = (light.voltage as BigDecimal).setScale(1, java.math.RoundingMode.HALF_UP)
    showChannel(ch, on, level, a)
    noteErrors(ch, light.errors ?: [])
  }
  if (anyMissing && !state.warnedProfile) {
    log.warn "${device.displayName}: the Shelly does not report all five lights; press Use Five Lights Profile"
    state.warnedProfile = true
  } else if (!anyMissing) {
    state.warnedProfile = false
  }
  sendEvent(name: "switch", value: anyOn ? "on" : "off")
  sendEvent(name: "level", value: top, unit: "%")
  sendEvent(name: "power", value: power.setScale(1, java.math.RoundingMode.HALF_UP), unit: "W")
  // Current and voltage are reported only "if applicable" by Shelly's API, so each is sent only when it came back.
  if (perTrack) {
    sendEvent(name: "amperage", value: amps.setScale(2, java.math.RoundingMode.HALF_UP), unit: "A")
    sendEvent(name: "trackCurrents", value: perTrack.join(", "))
  }
  if (volts != null) sendEvent(name: "voltage", value: volts, unit: "V")
}

private void showChannel(int ch, boolean on, int level, BigDecimal amps) {
  def child = getChildDevice(childDni(ch))
  if (!child) return
  List events = [[name: "switch", value: on ? "on" : "off", descriptionText: "${child.displayName} is ${on ? 'on' : 'off'}"]]
  int shown = on ? level : 0
  events << [name: "level", value: shown, unit: "%", descriptionText: "${child.displayName} is at ${shown}%"]
  // A Generic Component Dimmer has no amperage and leaves it out.
  if (amps != null) events << [name: "amperage", value: amps, unit: "A"]
  if (txtEnable && child.currentValue("switch") != (on ? "on" : "off")) log.info "${child.displayName} is ${on ? 'on' : 'off'}"
  child.parse(events)
}

// Overcurrent, overtemperature and the like, logged once each time they change.
private void noteErrors(int ch, List errors) {
  String now = errors.join(", ")
  String key = "errors" + ch
  if ((state[key] ?: "") != now) {
    state[key] = now
    if (now) log.warn "${device.displayName}: ${channelLabel(ch)} reports ${now}"
    else log.info "${device.displayName}: ${channelLabel(ch)} reports no errors now"
  }
}

// Three readings in a row with no answer mark the Shelly offline. The trains' safety off is the Shelly's own, so it
// still works; the hub just cannot tell what the outputs are doing.
private void missed(resp) {
  state.misses = ((state.misses ?: 0) as Integer) + 1
  if (state.misses == 3) {
    log.warn "${device.displayName}: the Shelly at ${address()} has not answered three times (${resp.getErrorMessage() ?: 'no answer'}); marking it offline"
    sendEvent(name: "healthStatus", value: "offline")
  }
}

private void answered() {
  if (device.currentValue("healthStatus") != "online") {
    if ((state.misses ?: 0) >= 3) log.info "${device.displayName}: the Shelly answers again"
    sendEvent(name: "healthStatus", value: "online")
  }
  state.misses = 0
}
