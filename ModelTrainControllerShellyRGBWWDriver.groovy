/**
 * Model Train Controller Shelly RGBWW - a Shelly Pro RGBWW PM as five separate dimmers, one train to an output.
 *
 * Version 1.7. It has its own number, apart from the app's.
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
 * What goes to all five outputs goes one request at a time (1.4, 2027-01-01). Shelly allows 6 connections at once, and
 * until then Configure sent 12 together and a command to all five sent 5, so the last of them, output 5's, could be
 * lost; the owner found output 5 wrong and this device's own On, Off and Set Level not working. Those three are gone from
 * this device since 1.4 as well ("I want Off, On & Set Level for each channel and not on the Shelly device"): each
 * output's own device has them. All Channels Off stays, to stop every train at once.
 *
 * The Shelly can have two addresses, Ethernet and Wi-Fi (1.5, 2027-01-01: the owner moved it from one to the other, its
 * address changed, and the hub could no longer turn a train off). Ethernet is used while it answers. What it does not
 * answer is sent to Wi-Fi at once, and so is everything after it, with Ethernet tried again each minute.
 *
 * The Shelly has a tile on the app's dashboards (1.7, 2027-01-01, the owner's request): red Offline, yellow Startup or
 * green Online, and which of its five channels answer. This driver works those out; each output's device carries them to
 * the app, which is given the outputs and not the Shelly, and the app's page comes back the same way.
 *
 * First run on the owner's Shelly 2026-12-31, its output voltages right by meter 2027-01-01. Before any train goes on,
 * check each output with a meter, from the supply's + to the output. The Shelly's own password (authentication) must be
 * off: this driver does not sign in.
 */
import groovy.json.JsonOutput
import groovy.transform.Field
import java.util.concurrent.ConcurrentHashMap

// The level last asked of each output, by device id and output. Not in state, which a second execution under way at the
// same moment could write over. Empty after a restart, when nothing is waiting to be sent.
@Field static final ConcurrentHashMap asked = new ConcurrentHashMap()

metadata {
  definition(name: "Model Train Controller Shelly RGBWW", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerShellyRGBWWDriver.groovy") {
    capability "Actuator"
    capability "PowerMeter"
    capability "CurrentMeter"
    capability "VoltageMeasurement"
    capability "Refresh"
    capability "Configuration"

    attribute "healthStatus", "enum", ["online", "offline", "unknown"]
    attribute "profile", "string"
    attribute "connection", "string"
    attribute "current1", "number"
    attribute "current2", "number"
    attribute "current3", "number"
    attribute "current4", "number"
    attribute "current5", "number"
    attribute "trackCurrents", "string"
    attribute "shellyState", "enum", ["online", "startup", "offline"]
    attribute "tile", "string"
    attribute "message", "string"

    command "allChannelsOff"
    command "recreateChannels"
    command "useFiveLightsProfile"
    command "reboot"
    command "addStatusTile"
  }

  preferences {
    // Still named ipAddress, so the address saved before there were two is kept.
    input name: "ipAddress", type: "text", title: "Shelly's Ethernet (LAN) address",
          description: "Used first whenever it answers. Such as 192.168.1.50, from the Shelly's own web page or your router. Leave it empty if there is no cable. Reserve it in the router.",
          required: false
    input name: "wifiAddress", type: "text", title: "Shelly's Wi-Fi address",
          description: "Used if there is no Ethernet address, or when that one does not answer. Reserve it in the router.",
          required: false
    input name: "firstTrack", type: "number", title: "First track number",
          description: "The output devices are Motor Control - Track this number to this number + 4. Use 6 on a second Shelly.",
          range: "1..995", defaultValue: 1
    input name: "safetyOffHours", type: "decimal", title: "Safety off: each output turns itself off after this many hours on (0 never)",
          description: "Kept in the Shelly, so it works without the hub. Keep it at or above the app's longest-run limit, 12 hours unless changed.",
          range: "0..168", defaultValue: 12
    input name: "pollSeconds", type: "enum", title: "Read the Shelly every",
          options: ["1": "1 second", "3": "3 seconds", "5": "5 seconds", "8": "8 seconds", "10": "10 seconds"],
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

private String cleaned(value) {
  String ip = (value ?: "").toString().trim()
  ip = ip.replaceFirst(/^https?:\/\//, "")
  return ip.replaceAll(/\/+$/, "")
}

// The addresses entered, Ethernet first.
private Map addresses() {
  return ["Ethernet": cleaned(settings.ipAddress), "Wi-Fi": cleaned(settings.wifiAddress)].findAll { it.value }
}

// The one in use: Ethernet unless it was the other that last answered.
private String connectionInUse() {
  List names = addresses().keySet() as List
  String last = asked[device.deviceNetworkId + "-via"]
  return names.contains(last) ? last : (names ? names[0] : null)
}

private void useConnection(String name) {
  if (connectionInUse() != name) log.warn "${device.displayName}: now using ${name}, ${addresses()[name]}"
  asked[device.deviceNetworkId + "-via"] = name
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
  // Shown by this device until 1.4, and never brought up to date again.
  ["switch", "level"].each { String name ->
    try {
      device.deleteCurrentState(name)
    } catch (Exception e) {
      if (logEnable) log.debug "${device.displayName}: could not clear ${name}: ${e.message}"
    }
  }
  createChannels()
  renameChannels(false)
  asked.remove(device.deviceNetworkId + "-via")
  if (!addresses()) {
    log.warn "${device.displayName}: set the Shelly's Ethernet or Wi-Fi address in Preferences and save"
    return
  }
  state.misses = 0
  List jobs = [[method: "Shelly.GetDeviceInfo", params: [:], kind: "info"]]
  // The safety settings go on their own, so that a setting this Shelly might refuse cannot take the safety off with it.
  channelIds().each { ch ->
    jobs << [method: "Light.SetConfig", params: [id: ch, config: JsonOutput.toJson(safetyConfig())], kind: "safety", channel: ch]
  }
  channelIds().each { ch ->
    jobs << [method: "Light.SetConfig", params: [id: ch, config: JsonOutput.toJson([transition_duration: 0])], kind: "setting",
             what: "instant changes on " + channelLabel(ch)]
  }
  jobs << [method: "ProRGBWWPM.SetConfig", params: [config: JsonOutput.toJson([hf_mode: settings.hfMode ? true : false])],
           kind: "setting", what: "high-frequency PWM"]
  sendNext(jobs)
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
  // The owner's choices (2027-01-01). One saved before then, such as 30, is read as 10.
  String seconds = settings.pollSeconds as String
  if (!(seconds in ["1", "3", "5", "8", "10"])) seconds = "10"
  return "*/${seconds} * * ? * *"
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

// --- The Shelly's own commands ------------------------------------------------------------------------------------

// Each output on its own, so one that fails does not stop the rest, and one after another (sendNext).
void allChannelsOff() {
  sendLights(channelIds().collect { ch -> lightJob(ch, 0) })
}

// Restarts the Shelly (1.6, 2027-01-01, the owner's request). Every output is turned off first, as they all come back off.
void reboot() {
  log.warn "${device.displayName}: turning every output off and restarting the Shelly; it is back in about half a minute"
  sendLights(channelIds().collect { ch -> lightJob(ch, 0) } + [[method: "Shelly.Reboot", params: [:], kind: "reboot"]])
  runIn(30, "afterReboot")
}

void afterReboot() {
  refresh()
}

void refresh() {
  rpc("Shelly.GetStatus", [:], "statusReply")
}

// Passed over while the last reading is still unanswered, or at one a second they would pile up on a slow Shelly.
void poll() {
  Long since = asked[device.deviceNetworkId + "-poll"] as Long
  if (since != null && now() - since < 12000) return
  asked[device.deviceNetworkId + "-poll"] = now()
  rpc("Shelly.GetStatus", [:], "pollReply")
  tryEthernet()
}

// On Wi-Fi with an Ethernet address entered, asks that one once a minute whether it is back.
private void tryEthernet() {
  if (connectionInUse() != "Wi-Fi" || !addresses()["Ethernet"]) return
  Long last = asked[device.deviceNetworkId + "-tried"] as Long
  if (last != null && now() - last < 60000) return
  asked[device.deviceNetworkId + "-tried"] = now()
  sendTo("Ethernet", "Shelly.GetDeviceInfo", [:], "ethernetReply", [second: true])
}

void ethernetReply(resp, Map data) {
  // The reply is used only if it is a Shelly's: something else may have been given the address since.
  def info = resp.hasError() ? null : replyJson(resp, data, true)
  if (info?.id) useConnection("Ethernet")
}

void pollReply(resp, Map data) {
  asked.remove(device.deviceNetworkId + "-poll")
  statusReply(resp, data)
}

// --- What the children ask --------------------------------------------------------------------------------------

void componentOn(cd) {
  Integer ch = channelOf(cd)
  if (ch == null) return
  sendLights([lightJob(ch, lastLevel(ch))])
}

void componentOff(cd) {
  Integer ch = channelOf(cd)
  if (ch == null) return
  sendLights([lightJob(ch, 0)])
}

void componentSetLevel(cd, level, duration = null) {
  Integer ch = channelOf(cd)
  if (ch == null) return
  int wanted = percent(level)
  if (wanted > 0) state["last" + ch] = wanted
  sendLights([lightJob(ch, wanted)])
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

// One output to a level, 0 being off.
private Map lightJob(int ch, int level, int attempt = 1) {
  Map params = level > 0 ? [id: ch, on: true, brightness: level] : [id: ch, on: false]
  return [method: "Light.Set", params: params, kind: "light", channel: ch, level: level, attempt: attempt]
}

// Read back a second later and again after five, so each child shows what the Shelly has rather than what was asked.
private void sendLights(List jobs) {
  jobs.findAll { it.kind == "light" }.each { job -> asked[askedKey(job.channel as Integer)] = job.level }
  sendNext(jobs)
  runIn(1, "refresh")
  runIn(5, "refreshAgain")
}

private String askedKey(int ch) {
  return device.deviceNetworkId + "-" + ch
}

// Not sent if the output has since been asked for something else, such as an on that came after this off.
private boolean stillWanted(Map job) {
  if (job.kind != "light") return true
  def latest = asked[askedKey(job.channel as Integer)]
  return latest == null || (latest as Integer) == (job.level as Integer)
}

// Sends the first and carries the rest along with it, to go when it is answered or has failed.
private void sendNext(List jobs) {
  List left = jobs.findAll { stillWanted(it as Map) }
  while (left) {
    Map job = left[0] as Map
    left = left.drop(1)
    if (logEnable && job.kind == "light") {
      log.debug "${device.displayName}: ${channelLabel(job.channel as Integer)} to ${(job.level as Integer) > 0 ? job.level + '%' : 'off'}"
    }
    // One that could not even be sent must not hold up the rest.
    if (rpc(job.method as String, job.params as Map, "jobReply", [job: job, rest: left])) return
  }
}

void jobReply(resp, Map data) {
  Map job = data.job as Map
  Map about = job + [method: data.method]
  try {
    if (job.kind == "light") commandReply(resp, about)
    else if (job.kind == "safety") safetyReply(resp, about)
    else if (job.kind == "info") deviceInfoReply(resp, about)
    else if (job.kind == "reboot") rebootReply(resp, about)
    else settingReply(resp, about)
  } catch (Exception e) {
    log.error "${device.displayName}: could not read the answer to ${data.method}: ${e.message}"
  }
  List rest = (data.rest ?: []) as List
  if (rest) sendNext(rest)
  // The last of several is read back from when it was sent, not from when the first was.
  else if (job.kind == "light") runIn(1, "refresh")
}

void refreshAgain() {
  refresh()
}

// An off that failed is sent up to four times more. An on that failed is not: by then the owner or the app may want it
// off. An off is dropped once the output has been asked for something else.
void retryOff(Map data) {
  Map job = lightJob(data.channel as Integer, 0, data.attempt as Integer)
  if (!stillWanted(job)) return
  sendNext([job])
}

// --- Talking to the Shelly ----------------------------------------------------------------------------------------

// Whether it was sent.
private boolean rpc(String method, Map params, String callback, Map data = [:]) {
  String name = connectionInUse()
  return name ? sendTo(name, method, params, callback, data) : false
}

private boolean sendTo(String name, String method, Map params, String callback, Map data) {
  Map query = [:]
  params.each { k, v -> query[k] = v as String }
  Map request = [uri: "http://" + addresses()[name], path: "/rpc/" + method, query: query, timeout: 5]
  Map passed = [:] + data
  passed.method = method
  passed.params = params
  passed.callback = callback
  passed.via = name
  try {
    asynchttpGet("anyReply", request, passed)
    return true
  } catch (Exception e) {
    log.error "${device.displayName}: could not send ${method}: ${e.message}"
    return false
  }
}

// Every answer comes here first. One that never came, as opposed to a Shelly that answered no, is asked for again at the
// other address, if there is one; the one that answers is used from then on.
void anyReply(resp, Map data) {
  if (!noAnswer(resp)) {
    if (data.second && data.callback != "ethernetReply") useConnection(data.via as String)
  } else if (!data.second) {
    // Another reply may have moved on to the other address already.
    String other = addresses().keySet().find { it != data.via }
    if (other) {
      // An off or an on overtaken by a later command is not sent again, but what was waiting behind it still goes.
      if (data.job && !stillWanted(data.job as Map)) {
        sendNext((data.rest ?: []) as List)
        return
      }
      if (sendTo(other, data.method as String, (data.params ?: [:]) as Map, data.callback as String, data + [second: true])) return
    }
  }
  switch (data.callback) {
    case "jobReply": jobReply(resp, data); break
    case "pollReply": pollReply(resp, data); break
    case "statusReply": statusReply(resp, data); break
    case "settingReply": settingReply(resp, data); break
    case "ethernetReply": ethernetReply(resp, data); break
  }
}

// The hub gives 408 for an address it cannot reach, as well as for one that is too slow.
private boolean noAnswer(resp) {
  return resp.hasError() && ((resp.getStatus() ?: 0) as Integer) in [0, 408]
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
  int ch = data.channel as Integer
  int level = data.level as Integer
  int attempt = data.attempt as Integer
  if (!resp.hasError()) {
    if (txtEnable) log.info "${device.displayName}: the Shelly took ${channelLabel(ch)} ${level > 0 ? 'at ' + level + '%' : 'off'}"
    return
  }
  replyJson(resp, data)
  if (level > 0) return
  if (attempt < 5) {
    log.warn "${device.displayName}: sending ${channelLabel(ch)} off again"
    runIn(2, "retryOff", [overwrite: false, data: [channel: ch, attempt: attempt + 1]])
  } else {
    log.error "${device.displayName}: ${channelLabel(ch)} could not be turned off after ${attempt} tries; turn off the track supply"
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

void rebootReply(resp, Map data) {
  if (resp.hasError()) {
    replyJson(resp, data)
    log.warn "${device.displayName}: the Shelly was not restarted"
  } else {
    log.info "${device.displayName}: the Shelly is restarting"
    asked[device.deviceNetworkId + "-restart"] = now()
    showHealth()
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
  noteUptime(status.sys?.uptime)
  state.reporting = channelIds().findAll { ch -> status["light:" + ch] != null }
  showHealth()
  if (data.via) sendEvent(name: "connection", value: "${data.via}, ${addresses()[data.via]}".toString())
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
    log.warn "${device.displayName}: the Shelly at ${addresses().values().join(" or ")} has not answered three times (${resp.getErrorMessage() ?: 'no answer'}); marking it offline"
    sendEvent(name: "healthStatus", value: "offline")
  }
  showHealth()
}

// --- The dashboard tile (1.7, 2027-01-01) --------------------------------------------------------------------------

// The Shelly tells how many seconds ago it started. An uptime shorter than the time since Reboot means it has restarted.
private void noteUptime(uptime) {
  state.uptime = uptime != null ? wholeNumber(uptime) : null
  Long restart = asked[device.deviceNetworkId + "-restart"] as Long
  if (restart != null && uptime != null && wholeNumber(uptime) * 1000L < now() - restart) asked.remove(device.deviceNetworkId + "-restart")
}

// Startup from Reboot until it is back, a minute at most, and for its first half minute of running however it was
// started. With its power off it is offline: nothing says it is starting until it answers.
private String shellyState() {
  Long restart = asked[device.deviceNetworkId + "-restart"] as Long
  if (restart != null && now() - restart < 60000) return "startup"
  String health = device.currentValue("healthStatus")
  if (health == "offline" || ((state.misses ?: 0) as Integer) >= 3) return "offline"
  if (health != "online" && !((state.reporting ?: []) as List)) return "startup"
  return state.uptime != null && (state.uptime as Integer) < 30 ? "startup" : "online"
}

// A channel is online when the Shelly answers and reports it. The hub drops an event that changes nothing.
private void showHealth() {
  String now = shellyState()
  boolean answering = ((state.misses ?: 0) as Integer) == 0 || now == "online"
  if (asked[device.deviceNetworkId + "-restart"] != null) answering = false
  List here = ((state.reporting ?: []) as List).collect { it as Integer }
  sendEvent(name: "shellyState", value: now)
  String all = JsonOutput.toJson([state: now, name: device.displayName,
                                  channels: channelIds().collect { ch -> now != "offline" && answering && here.contains(ch) }])
  channelIds().each { ch -> getChildDevice(childDni(ch))?.parse([[name: "shelly", value: all]]) }
}

// The app's page, by way of one of the outputs' devices.
void setShellyTile(String html) {
  sendEvent(name: "tile", value: html)
}

private void answered() {
  if (device.currentValue("healthStatus") != "online") {
    if ((state.misses ?: 0) >= 3) log.info "${device.displayName}: the Shelly answers again"
    sendEvent(name: "healthStatus", value: "online")
  }
  state.misses = 0
}

// Add Status Tile (1.7, the owner's request): the app puts the tile on its dashboards by itself, and this is for one that
// has been taken off. Hubitat cannot hide a command's button while the tile is there, so the app answers that it is.
void addStatusTile() {
  setShellyMessage("Asked Model Train Controller for the tile. If this does not change within a minute, click Save in the app and try again.")
  channelIds().each { ch ->
    getChildDevice(childDni(ch))?.parse([[name: "statusTile", value: "add", isStateChange: true]])
  }
}

void setShellyMessage(String text) {
  sendEvent(name: "message", value: text)
}
