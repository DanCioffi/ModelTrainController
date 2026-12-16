/**
 * Model Train Controller Contact Sensor - the virtual device of one of the app's sensors, on a dashboard or in a rule.
 *
 * Version 1.2. It has its own number, apart from the app's and the track driver's (2026-12-15).
 *
 * A driver of its own, by the owner's choice (2026-12-15). It only shows: the Model Train Controller app sets "contact"
 * to open or closed as the real contact sensor or relay changes, a relay's on being closed.
 */
metadata {
  definition(name: "Model Train Controller Contact Sensor", namespace: "modelTrainController",
             author: "Model Train Controller") {
    capability "Sensor"
    capability "ContactSensor"

    // The light for an Attribute tile: red off, yellow delay, green on, for the track the sensor controls (2026-12-15).
    attribute "tile", "string"
  }
}
