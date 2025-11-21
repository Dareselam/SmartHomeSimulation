package SmartHomeApp;


import javafx.application.Application;
import javafx.application.Platform;
import javafx.animation.AnimationTimer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/* ---------------------------
   Interfaces & Core Patterns
   --------------------------- */

interface Observer {
    void update(String eventType, Object data);
}

interface Subject {
    void registerObserver(Observer o);
    void removeObserver(Observer o);
    void notifyObservers(String eventType, Object data);
}

interface Logger {
    void log(String message);
}

/* ---------------------------
   Abstract Device
   --------------------------- */

abstract class Device implements Observer {
    protected String name;
    protected boolean status = false; // ON = true, OFF = false
    protected Logger logger;          // used to write events to the hub UI

    public Device(String name) {
        this.name = name;
    }

    public void setLogger(Logger logger) {
        this.logger = logger;
    }

    public String getName() { return name; }

    public boolean isOn() { return status; }

    public void turnOn() {
        if (!status) {
            status = true;
            if (logger != null) logger.log(name + " turned ON");
        }
    }

    public void turnOff() {
        if (status) {
            status = false;
            if (logger != null) logger.log(name + " turned OFF");
        }
    }

    // update to be implemented by each concrete device
}

/* ---------------------------
   Concrete Devices
   --------------------------- */

class Light extends Device {
    private double brightness = 1.0; // ranges between 0.0 - 1.0

    public Light(String name) { super(name); }

    public void setBrightness(double b) {
        brightness = Math.max(0.0, Math.min(1.0, b));//any number more than one is counted as one
        if (logger != null) logger.log(name + " brightness set to " + String.format("%.2f", brightness));
    }

    public double getBrightness() { return brightness; }

    @Override
    public void update(String eventType, Object data) {
        if ("LOW_LIGHT".equals(eventType)) {
            turnOn();
            setBrightness(0.9);
        } else if ("BRIGHT_LIGHT".equals(eventType)) {
            turnOff();
        } else if ("MANUAL_TOGGLE".equals(eventType)) {
            // manual toggle may be triggered by UI
            if (status) turnOff(); else turnOn();
        }
    }
}

class Thermostat extends Device {
    private double setPoint = 22.0;    // the thermostat's target
    private double current = 22.0;     // last known ambient temp

    public Thermostat(String name) { super(name); }

    public double getSetPoint() { return setPoint; }
    public double getCurrent() { return current; }

    public void setSetPoint(double s) {
        this.setPoint = s;
        if (logger != null) logger.log(name + " setpoint set to " + String.format("%.1f", s) + "°C");
    }

    @Override
    public void update(String eventType, Object data) {
        if ("COLD".equals(eventType)) {
            // it's cold: turn heating ON until setpoint reached
            if (data instanceof Double) {
                current = (Double) data;
            }
            turnOn(); // heating on
            if (logger != null) logger.log(name + " detected cold (" + String.format("%.1f", current) + "°C): heating ON");
        } else if ("HOT".equals(eventType)) {
            if (data instanceof Double) {
                current = (Double) data;
            }
            turnOff(); // cooling/heat off
            if (logger != null) logger.log(name + " detected hot (" + String.format("%.1f", current) + "°C): heating OFF");
        } else if ("TEMP_UPDATE".equals(eventType)) {
            if (data instanceof Double) current = (Double) data;
            // auto adjust based on proximity to setpoint
            if (current < setPoint - 0.5) turnOn();
            else if (current > setPoint + 0.5) turnOff();
        }
    }
}

class DoorLock extends Device {
    private final int pin; // simple integer PIN 
    private boolean locked = true; // start locked

    public DoorLock(String name, int pin) {
        super(name);
        this.pin = pin;
        this.locked = true;
    }

    public boolean unlock(int input) {
        if (input == pin) {
            locked = false;
            status = true; // unlocked considered ON state
            if (logger != null) logger.log(name + " unlocked with correct PIN");
            return true;
        } else {
            if (logger != null) logger.log(name + ": incorrect PIN attempt");
            return false;
        }
    }

    public void lock() {
        locked = true;
        status = false;
        if (logger != null) logger.log(name + " locked");
    }

    public boolean isLocked() {
        return locked;
    }

    @Override
    public void update(String eventType, Object data) {
        // supports NIGHT auto-lock events
        if ("NIGHT".equals(eventType)) {
            lock();
        }
    }
}

/* ---------------------------
   Sensors (Subjects)
   --------------------------- */

class LightSensor implements Subject {
    private final List<Observer> observers = new ArrayList<>();
    private double ambient = 1.0; // 0..1 (1 = bright day)

    @Override
    public void registerObserver(Observer o) { observers.add(o); }

    @Override
    public void removeObserver(Observer o) { observers.remove(o); }

    @Override
    public void notifyObservers(String eventType, Object data) {
        for (Observer o : new ArrayList<>(observers)) o.update(eventType, data);
    }

    public void updateAmbient(double newAmbient) {
        this.ambient = Math.max(0.0, Math.min(1.0, newAmbient));
        // thresholds produce events for interested devices
        if (ambient < 0.30) notifyObservers("LOW_LIGHT", ambient);
        else if (ambient > 0.70) notifyObservers("BRIGHT_LIGHT", ambient);
        // always tell observers about raw ambient if they want it
        notifyObservers("AMBIENT_UPDATE", ambient);
    }

    public double getAmbient() { return ambient; }
}

class TemperatureSensor implements Subject {
    private final List<Observer> observers = new ArrayList<>();
    private double temperature = 22.0; // degrees Celsius

    @Override
    public void registerObserver(Observer o) { observers.add(o); }

    @Override
    public void removeObserver(Observer o) { observers.remove(o); }

    @Override
    public void notifyObservers(String eventType, Object data) {
        for (Observer o : new ArrayList<>(observers)) o.update(eventType, data);
    }

    public void updateTemperature(double newTemp) {
        this.temperature = newTemp;
        // thresholds for heating/cooling
        if (temperature < 18.0) notifyObservers("COLD", temperature);
        else if (temperature > 26.0) notifyObservers("HOT", temperature);
        // always provide raw updates
        notifyObservers("TEMP_UPDATE", temperature);
    }

    public double getTemperature() { return temperature; }
}

/* ---------------------------
   SmartHomeHub - coordinator & logger
   --------------------------- */

class SmartHomeHub implements Logger {
    private final LightSensor lightSensor;
    private final TemperatureSensor tempSensor;
    private final List<Device> devices = new ArrayList<>();
    private final List<Light> lights = new ArrayList<>();
    private final List<Thermostat> thermostats = new ArrayList<>();
    private final List<DoorLock> doors = new ArrayList<>();

    private final Logger externalLogger; // UI logger 

    public SmartHomeHub(LightSensor ls, TemperatureSensor ts, Logger uiLogger) {
        this.lightSensor = ls;
        this.tempSensor = ts;
        this.externalLogger = uiLogger;
    }

    public void addLight(Light l) {
        l.setLogger(this);
        devices.add(l);
        lights.add(l);
        lightSensor.registerObserver(l);
    }

    public void addThermostat(Thermostat t) {
        t.setLogger(this);
        devices.add(t);
        thermostats.add(t);
        tempSensor.registerObserver(t);
    }

    public void addDoor(DoorLock d) {
        d.setLogger(this);
        devices.add(d);
        doors.add(d);
        // doors do not automatically subscribe to light/temp sensors, but can subscribe to hub events
    }

    public List<Device> getDevices() { return devices; }
    public LightSensor getLightSensor() { return lightSensor; }
    public TemperatureSensor getTemperatureSensor() { return tempSensor; }

    // allow hub to broadcast global events (e.g. NIGHT)
    public void broadcast(String eventType, Object data) {
        for (Device d : devices) d.update(eventType, data);
    }

    // Logger implementation passes into UI logger
    @Override
    public void log(String message) {
        String time = LocalTime.now().withNano(0).toString();
        externalLogger.log("[" + time + "] " + message);
    }
}

/* ---------------------------
   JavaFX UI + Simulation
   --------------------------- */

public class SmartHomeApp extends Application implements Logger {

    // Environment
    private double ambientLight = 1.0; // 0..1
    private double temperature = 22.0; // deg celsious
    private double lastLoggedSetpoint = 22.0;  // i set it randomly

    private final Random rnd = new Random();

    // UI Components
    private TextArea logArea;
    private Label ambientLabel;
    private Label tempLabel;
    private Circle lightIndicator;       // visual for a light
    private Label lightStatusLabel;
    private Label thermostatStatusLabel;
    private Label doorStatusLabel;
    private TextField pinField;
    private Button unlockBtn;
    private Button lockBtn;
    private ToggleButton dayNightToggle; // manual Day/Night override

    // Smart home objects
    private LightSensor lightSensor;
    private TemperatureSensor tempSensor;
    private SmartHomeHub hub;

    private Light demoLight;
    private Thermostat demoThermostat;
    private DoorLock demoDoor;
    

    @Override
    public void start(Stage primaryStage) {
        // Sensors & hub
        lightSensor = new LightSensor();
        tempSensor = new TemperatureSensor();
        hub = new SmartHomeHub(lightSensor, tempSensor, this);

        // Devices
        demoLight = new Light("Living Room Light");
        demoThermostat = new Thermostat("Main Thermostat");
        demoDoor = new DoorLock("Front Door", 1234); 
        

        hub.addLight(demoLight);
        hub.addThermostat(demoThermostat);
        hub.addDoor(demoDoor);

        // Build UI
        logArea = new TextArea();
        logArea.setEditable(false);
        VBox.setVgrow(logArea, Priority.ALWAYS);
logArea.setMaxHeight(Double.MAX_VALUE);


        ambientLabel = new Label();
        tempLabel = new Label();

        // Light display
        lightIndicator = new Circle(24);
        updateLightIndicator(); // initial color
        lightStatusLabel = new Label();
        Button manualLightToggle = new Button("Toggle Light Manually");
        manualLightToggle.setOnAction(e -> {
            // trigger a manual toggle event to all lights only
            demoLight.update("MANUAL_TOGGLE", null);
            // UI label/log will update via logger calls already sent from device
            updateAllStatusLabels();
        });

        // Thermostat display
        thermostatStatusLabel = new Label();
                // Thermostat manual setpoint slider
        Slider tempSlider = new Slider(16, 30, demoThermostat.getSetPoint());
        tempSlider.setShowTickMarks(true);
        tempSlider.setShowTickLabels(true);
        tempSlider.setMajorTickUnit(2);
        tempSlider.valueProperty().addListener((obs, oldV, newV) -> {
    double v = newV.doubleValue();
    demoThermostat.setSetPoint(v);

    // Only log if change is >= 0.5°C
    if (Math.abs(v - lastLoggedSetpoint) >= 0.5) {
        log("Thermostat setpoint manually changed to " + String.format("%.1f", v) + "°C");
        lastLoggedSetpoint = v;
    }
});

        Button thermostatToggle = new Button("Toggle Thermostat");
thermostatToggle.setOnAction(e -> {
    if (demoThermostat.isOn()) demoThermostat.turnOff();
    else demoThermostat.turnOn();
    updateAllStatusLabels();
});


        // Door display & PIN
        doorStatusLabel = new Label();
        pinField = new TextField();
        pinField.setPromptText("Enter PIN (e.g. 1234)");
        pinField.setMaxWidth(120);

        unlockBtn = new Button("Unlock");
        unlockBtn.setOnAction(e -> {
            try {
                int pin = Integer.parseInt(pinField.getText().trim());
                boolean ok = demoDoor.unlock(pin);
                if (!ok) log("PIN incorrect for " + demoDoor.getName());
            } catch (NumberFormatException ex) {
                log("Invalid PIN format");
            }
            updateAllStatusLabels();
            pinField.clear();
        });

        lockBtn = new Button("Lock");
        lockBtn.setOnAction(e -> {
            demoDoor.lock();
            updateAllStatusLabels();
            pinField.clear();

        });

        // Day/Night toggle (manual override)
        dayNightToggle = new ToggleButton("Day Mode");
        dayNightToggle.setOnAction(e -> {
            boolean day = dayNightToggle.isSelected();
            dayNightToggle.setText(day ? "Day Mode" : "Night Mode");
            // Optionally broadcast a NIGHT event when switched to Night Mode
            if (!day) {
                hub.log("Manual: NIGHT mode activated (auto-locking doors)");
                hub.broadcast("NIGHT", null);
            } else {
                hub.log("Manual: DAY mode activated");
            }
        });
        dayNightToggle.setSelected(true); // start in day mode

        // Layout
        VBox leftCol = new VBox(10,
                ambientLabel,
                tempLabel,
                new HBox(8, new Label("Light:"), lightIndicator, lightStatusLabel),
                manualLightToggle,
                new Separator(),
                new Label("Thermostat:"),

new HBox(10,
    new VBox(5,
        thermostatStatusLabel,
        tempSlider
    ),
    thermostatToggle
),

new Separator(),

                new HBox(8, new Label("Door:"), doorStatusLabel),
                new HBox(8, pinField, unlockBtn, lockBtn),
                new Separator(),
                dayNightToggle
        );
        leftCol.setPadding(new Insets(12));
        

        VBox rightCol = new VBox(10, new Label("System Log"), logArea);
        rightCol.setPadding(new Insets(12));
        

        
        HBox root = new HBox(12, leftCol, rightCol);
        HBox.setHgrow(leftCol, Priority.ALWAYS);
        HBox.setHgrow(rightCol, Priority.ALWAYS);

        leftCol.setMaxWidth(Double.MAX_VALUE);
        rightCol.setMaxWidth(Double.MAX_VALUE);

        Scene scene = new Scene(root, 740, 420);

        primaryStage.setTitle("Smart Home Simulation");
        primaryStage.setScene(scene);
        primaryStage.show();

        // Start the simulation loop (AnimationTimer for smooth updates)
        startSimulation();
        updateAllStatusLabels();
    }

    private void startSimulation() {
        AnimationTimer timer = new AnimationTimer() {
            long lastUpdate = 0;
            @Override
            public void handle(long now) {
                // run approx 25 FPS
                if (now - lastUpdate >= 2_000_000_000L) {

                    tickEnvironment();
                    lastUpdate = now;
                }
            }
        };
        timer.start();
    }

    // random-walk style environment updates
    private void tickEnvironment() {
        // ambient light random walk (slow)
        ambientLight += (rnd.nextDouble() - 0.5) * 0.02; // small drift
        ambientLight = clamp(ambientLight, 0.0, 1.0);

        // temperature random walk (small slow variation)
        temperature += (rnd.nextDouble() - 0.5) * 0.15;
        temperature = clamp(temperature, 10.0, 35.0);

        // push values to sensors (they will notify relevant devices)
        lightSensor.updateAmbient(ambientLight);
        tempSensor.updateTemperature(temperature);

        // Update GUI labels, indicators and device statuses
        Platform.runLater(() -> {
            ambientLabel.setText(String.format("Ambient Light: %.2f (0=dark,1=bright)", ambientLight));
            tempLabel.setText(String.format("Temperature: %.1f °C", temperature));
            updateAllStatusLabels();
        });
    }

    private void updateAllStatusLabels() {
        // Light visual: color yellow if ON, gray if off; 
        updateLightIndicator();

        lightStatusLabel.setText(demoLight.isOn() ? "ON" : "OFF");
        thermostatStatusLabel.setText(String.format("%s (current: %.1f°C, set: %.1f°C)",
                demoThermostat.isOn() ? "HEATING" : "IDLE",
                demoThermostat.getCurrent(), demoThermostat.getSetPoint()));
        doorStatusLabel.setText(demoDoor.isLocked() ? "LOCKED" : "UNLOCKED");
    }

    private void updateLightIndicator() {
        // color & opacity reflect status & brightness
        if (demoLight.isOn()) {
            lightIndicator.setFill(Color.rgb(255, 220, 130, demoLight.getBrightness()));
            lightIndicator.setStroke(Color.ORANGE);
        } else {
            lightIndicator.setFill(Color.rgb(120, 120, 120, 0.4));
            lightIndicator.setStroke(Color.GRAY);
        }
    }

    private double clamp(double v, double a, double b) {
        return Math.max(a, Math.min(b, v));
    }

    // UI Logger implementation (writes to logArea)
    @Override
    public void log(String message) {
        Platform.runLater(() -> {
            logArea.appendText(message + "\n");
        });
    }

    // main
    public static void main(String[] args) {
        launch(args);
    }
}
