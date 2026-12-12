package com.strickland.jeepdash.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Short plain-English names for OBD-II trouble codes, for the Codes screens and the Full truck test log. A code is
 * its two bytes as the engine computer sends them (0x0128 for P0128). Two tables:
 * <ul>
 * <li>{@link #generic}: the SAE-defined powertrain codes (P0000-P0999 and the common P2xxx), the same on every make;</li>
 * <li>{@link #gm}: a small set of GM-only P1xxx codes for 1999-2003 GM trucks (marked as GM below), only those that are
 * well known. Another make's P1xxx means something else, so the Cayenne never uses this table.</li>
 * </ul>
 * Anything else gives null; the screens then say "Tap to look it up".
 */
public final class ObdCodeNames {
    private ObdCodeNames() { }

    private static final Map<Integer, String> GENERIC = new HashMap<>(), GM = new HashMap<>();

    /** The code as scan tools write it: P, C, B or U by the top two bits, then four hex digits (0x4123 is C0123). */
    public static String label(int code) {
        return "PCBU".charAt((code >> 14) & 3) + String.format(Locale.US, "%04X", code & 0x3fff);
    }

    /** The SAE-generic powertrain name (P0xxx, P2xxx); null for anything else, other systems and P1xxx included. */
    public static String generic(int code) {
        int c = code & 0xffff;
        return GENERIC.get(c);
    }

    /** The GM-only name for 1999-2003 GM trucks (P1xxx); null when not listed. */
    public static String gm(int code) { return GM.get(code & 0xffff); }

    /** Generic name, else the GM one; null when neither knows it. */
    public static String describe(int code) {
        String g = generic(code);
        return g != null ? g : gm(code);
    }

    /** "Tap to look it up" when neither table has the code. */
    public static final String UNKNOWN = "Tap to look it up";

    /** The name, or {@link #UNKNOWN}. */
    public static String text(int code) {
        String d = describe(code);
        return d != null ? d : UNKNOWN;
    }

    /** "P0128 Thermostat: engine slow to warm up", or "P0999 Tap to look it up" for an unknown code. */
    public static String line(int code) { return label(code) + " " + text(code); }

    private static void g(int code, String text) { GENERIC.put(code, text); }

    private static void row(Map<Integer, String> into, String row) {
        int bar = row.indexOf('|');
        into.put(Integer.parseInt(row.substring(0, bar), 16), row.substring(bar + 1));
    }

    /** A code as its number reads (201 for P0201) to the two bytes the truck sends (0x0201); the digits are decimal, the bytes hex. */
    private static int d(int number) { return Integer.parseInt(Integer.toString(number), 16); }

    private static void rows(String... rows) { for (String r : rows) row(GENERIC, r); }

    static {
        // ---- P00xx: fuel and air metering, auxiliary controls ----
        rows(
            "0001|Fuel volume regulator control circuit",
            "0002|Fuel volume regulator range/performance",
            "0003|Fuel volume regulator circuit low",
            "0004|Fuel volume regulator circuit high",
            "0010|Intake cam actuator circuit, bank 1",
            "0011|Intake cam timing over-advanced, bank 1",
            "0012|Intake cam timing over-retarded, bank 1",
            "0013|Exhaust cam actuator circuit, bank 1",
            "0014|Exhaust cam timing over-advanced, bank 1",
            "0015|Exhaust cam timing over-retarded, bank 1",
            "0016|Crank and cam position do not match, bank 1",
            "0017|Crank and exhaust cam position do not match, bank 1",
            "0018|Crank and cam position do not match, bank 2",
            "0019|Crank and exhaust cam position do not match, bank 2",
            "0020|Intake cam actuator circuit, bank 2",
            "0021|Intake cam timing over-advanced, bank 2",
            "0022|Intake cam timing over-retarded, bank 2",
            "0023|Exhaust cam actuator circuit, bank 2",
            "0024|Exhaust cam timing over-advanced, bank 2",
            "0025|Exhaust cam timing over-retarded, bank 2",
            "0026|Intake valve lift control circuit, bank 1",
            "0027|Exhaust valve lift control circuit, bank 1",
            "0040|O2 sensors swapped, bank 1 and bank 2 sensor 1",
            "0041|O2 sensors swapped, bank 1 and bank 2 sensor 2",
            "0087|Fuel rail pressure too low",
            "0088|Fuel rail pressure too high",
            "0089|Fuel pressure regulator performance",
            "0090|Fuel pressure regulator control circuit",
            "0091|Fuel pressure regulator circuit low",
            "0092|Fuel pressure regulator circuit high",
            "0069|Barometric pressure and MAP sensors disagree");
        // O2 heaters: sensor 1 then sensor 2 (then sensor 3) for each bank
        String[] nm = {"bank 1 sensor 1", "bank 1 sensor 2", "bank 1 sensor 3", "bank 2 sensor 1", "bank 2 sensor 2", "bank 2 sensor 3"};
        int[] heater = {0x30, 0x36, 0x42, 0x50, 0x56, 0x62};
        for (int i = 0; i < 6; i++) {
            g(heater[i], "O2 heater circuit, " + nm[i]);
            g(heater[i] + 1, "O2 heater circuit low, " + nm[i]);
            g(heater[i] + 2, "O2 heater circuit high, " + nm[i]);
        }
        g(0x53, "O2 heater resistance, bank 1 sensor 1");
        g(0x54, "O2 heater resistance, bank 1 sensor 2");
        g(0x59, "O2 heater resistance, bank 2 sensor 1");
        g(0x60, "O2 heater resistance, bank 2 sensor 2");

        // ---- P01xx: fuel and air metering (sensors) ----
        rows(
            "0100|Mass air flow sensor circuit",
            "0101|Mass air flow sensor range/performance",
            "0102|Mass air flow sensor circuit low",
            "0103|Mass air flow sensor circuit high",
            "0104|Mass air flow sensor circuit intermittent",
            "0105|MAP/barometric pressure sensor circuit",
            "0106|MAP sensor range/performance",
            "0107|MAP sensor circuit low",
            "0108|MAP sensor circuit high",
            "0109|MAP sensor circuit intermittent",
            "0110|Intake air temp sensor circuit",
            "0111|Intake air temp sensor range/performance",
            "0112|Intake air temp sensor circuit low",
            "0113|Intake air temp sensor circuit high",
            "0114|Intake air temp sensor circuit intermittent",
            "0115|Coolant temp sensor circuit",
            "0116|Coolant temp sensor range/performance",
            "0117|Coolant temp sensor circuit low",
            "0118|Coolant temp sensor circuit high",
            "0119|Coolant temp sensor circuit intermittent",
            "0120|Throttle position sensor A circuit",
            "0121|Throttle position sensor A range/performance",
            "0122|Throttle position sensor A circuit low",
            "0123|Throttle position sensor A circuit high",
            "0124|Throttle position sensor A circuit intermittent",
            "0125|Coolant too cold for closed loop fuel control",
            "0126|Coolant too cold for stable operation",
            "0127|Intake air temperature too high",
            "0128|Thermostat: engine slow to warm up",
            "0129|Barometric pressure too low",
            "0170|Fuel trim problem, bank 1",
            "0171|Fuel system too lean, bank 1",
            "0172|Fuel system too rich, bank 1",
            "0173|Fuel trim problem, bank 2",
            "0174|Fuel system too lean, bank 2",
            "0175|Fuel system too rich, bank 2",
            "0176|Fuel composition sensor circuit",
            "0177|Fuel composition sensor range/performance",
            "0178|Fuel composition sensor circuit low",
            "0179|Fuel composition sensor circuit high",
            "0180|Fuel temp sensor A circuit",
            "0181|Fuel temp sensor A range/performance",
            "0182|Fuel temp sensor A circuit low",
            "0183|Fuel temp sensor A circuit high",
            "0190|Fuel rail pressure sensor circuit",
            "0191|Fuel rail pressure sensor range/performance",
            "0192|Fuel rail pressure sensor circuit low",
            "0193|Fuel rail pressure sensor circuit high",
            "0194|Fuel rail pressure sensor circuit intermittent",
            "0195|Engine oil temp sensor circuit",
            "0196|Engine oil temp sensor range/performance",
            "0197|Engine oil temp sensor circuit low",
            "0198|Engine oil temp sensor circuit high");
        // O2 sensors: six sensors, six conditions each (circuit, low, high, slow response, no activity, heater)
        int[] o2 = {130, 136, 142, 150, 156, 162};      // as the code numbers read: P0130, P0136 ...
        for (int i = 0; i < 6; i++) {
            int b = o2[i];
            g(d(b), "O2 sensor circuit, " + nm[i]);
            g(d(b + 1), "O2 sensor reads low (lean), " + nm[i]);
            g(d(b + 2), "O2 sensor reads high (rich), " + nm[i]);
            g(d(b + 3), "O2 sensor slow response, " + nm[i]);
            g(d(b + 4), "O2 sensor no activity, " + nm[i]);
            g(d(b + 5), "O2 sensor heater circuit, " + nm[i]);
        }

        // ---- P02xx: injectors, throttle, boost ----
        g(0x200, "Injector circuit");
        for (int cyl = 1; cyl <= 12; cyl++) g(d(200 + cyl), "Injector circuit, cylinder " + cyl);
        rows(
            "0213|Cold start injector 1 circuit",
            "0214|Cold start injector 2 circuit",
            "0215|Engine shutoff solenoid circuit",
            "0216|Injection timing control circuit",
            "0217|Engine overtemperature",
            "0218|Transmission overtemperature",
            "0219|Engine overspeed",
            "0220|Throttle position sensor B circuit",
            "0221|Throttle position sensor B range/performance",
            "0222|Throttle position sensor B circuit low",
            "0223|Throttle position sensor B circuit high",
            "0224|Throttle position sensor B circuit intermittent",
            "0225|Throttle position sensor C circuit",
            "0230|Fuel pump primary circuit",
            "0231|Fuel pump secondary circuit low",
            "0232|Fuel pump secondary circuit high",
            "0233|Fuel pump secondary circuit intermittent",
            "0234|Turbo overboost",
            "0235|Turbo boost sensor A circuit",
            "0236|Turbo boost sensor A range/performance",
            "0237|Turbo boost sensor A circuit low",
            "0238|Turbo boost sensor A circuit high",
            "0243|Wastegate solenoid A circuit",
            "0245|Wastegate solenoid A circuit low",
            "0246|Wastegate solenoid A circuit high",
            "0261|Injector circuit low, cylinder 1",
            "0262|Injector circuit high, cylinder 1",
            "0264|Injector circuit low, cylinder 2",
            "0265|Injector circuit high, cylinder 2",
            "0267|Injector circuit low, cylinder 3",
            "0268|Injector circuit high, cylinder 3",
            "0270|Injector circuit low, cylinder 4",
            "0271|Injector circuit high, cylinder 4",
            "0273|Injector circuit low, cylinder 5",
            "0274|Injector circuit high, cylinder 5",
            "0276|Injector circuit low, cylinder 6",
            "0277|Injector circuit high, cylinder 6",
            "0279|Injector circuit low, cylinder 7",
            "0280|Injector circuit high, cylinder 7",
            "0282|Injector circuit low, cylinder 8",
            "0283|Injector circuit high, cylinder 8",
            "0299|Turbo underboost");

        // ---- P03xx: ignition, misfire, cam and crank, knock ----
        g(0x300, "Random/multiple cylinder misfire");
        for (int cyl = 1; cyl <= 12; cyl++) g(d(300 + cyl), "Cylinder " + cyl + " misfire");
        rows(
            "0313|Misfire with low fuel",
            "0314|Single cylinder misfire (cylinder not known)",
            "0315|Crank position system variation not learned",
            "0316|Misfire in the first 1000 revs after start",
            "0320|Crank/engine speed sensor circuit",
            "0321|Crank/engine speed sensor range/performance",
            "0322|Crank/engine speed sensor no signal",
            "0323|Crank/engine speed sensor intermittent",
            "0324|Knock control system error",
            "0325|Knock sensor 1 circuit, bank 1",
            "0326|Knock sensor 1 range/performance, bank 1",
            "0327|Knock sensor 1 circuit low, bank 1",
            "0328|Knock sensor 1 circuit high, bank 1",
            "0329|Knock sensor 1 circuit intermittent, bank 1",
            "0330|Knock sensor 2 circuit, bank 2",
            "0331|Knock sensor 2 range/performance, bank 2",
            "0332|Knock sensor 2 circuit low, bank 2",
            "0333|Knock sensor 2 circuit high, bank 2",
            "0334|Knock sensor 2 circuit intermittent, bank 2",
            "0335|Crank position sensor A circuit",
            "0336|Crank position sensor A range/performance",
            "0337|Crank position sensor A circuit low",
            "0338|Crank position sensor A circuit high",
            "0339|Crank position sensor A circuit intermittent",
            "0340|Cam position sensor circuit",
            "0341|Cam position sensor range/performance",
            "0342|Cam position sensor circuit low",
            "0343|Cam position sensor circuit high",
            "0344|Cam position sensor circuit intermittent",
            "0345|Cam position sensor circuit, bank 2",
            "0346|Cam position sensor range/performance, bank 2",
            "0347|Cam position sensor circuit low, bank 2",
            "0348|Cam position sensor circuit high, bank 2",
            "0349|Cam position sensor circuit intermittent, bank 2",
            "0350|Ignition coil primary/secondary circuit",
            "0365|Cam position sensor B circuit, bank 1",
            "0366|Cam position sensor B range/performance, bank 1",
            "0367|Cam position sensor B circuit low, bank 1",
            "0368|Cam position sensor B circuit high, bank 1",
            "0385|Crank position sensor B circuit",
            "0386|Crank position sensor B range/performance",
            "0387|Crank position sensor B circuit low",
            "0388|Crank position sensor B circuit high");
        for (int coil = 1; coil <= 12; coil++) g(d(350 + coil), "Ignition coil " + (char) ('A' + coil - 1) + " circuit");

        // ---- P04xx: emissions: EGR, secondary air, catalyst, EVAP, fans ----
        rows(
            "0400|EGR flow problem",
            "0401|EGR flow too low",
            "0402|EGR flow too high",
            "0403|EGR control circuit",
            "0404|EGR range/performance",
            "0405|EGR sensor A circuit low",
            "0406|EGR sensor A circuit high",
            "0407|EGR sensor B circuit low",
            "0408|EGR sensor B circuit high",
            "0409|EGR sensor A circuit",
            "0410|Secondary air injection system",
            "0411|Secondary air injection: wrong flow",
            "0412|Secondary air switching valve A circuit",
            "0418|Secondary air pump relay A circuit",
            "0420|Catalyst efficiency below threshold, bank 1",
            "0421|Catalyst warm-up efficiency below threshold, bank 1",
            "0422|Main catalyst efficiency below threshold, bank 1",
            "0423|Heated catalyst efficiency below threshold, bank 1",
            "0424|Heated catalyst temperature below threshold, bank 1",
            "0430|Catalyst efficiency below threshold, bank 2",
            "0431|Catalyst warm-up efficiency below threshold, bank 2",
            "0432|Main catalyst efficiency below threshold, bank 2",
            "0433|Heated catalyst efficiency below threshold, bank 2",
            "0434|Heated catalyst temperature below threshold, bank 2",
            "0440|EVAP system problem",
            "0441|EVAP purge flow wrong",
            "0442|EVAP small leak",
            "0443|EVAP purge valve circuit",
            "0444|EVAP purge valve circuit open",
            "0445|EVAP purge valve circuit shorted",
            "0446|EVAP vent control circuit",
            "0447|EVAP vent control circuit open",
            "0448|EVAP vent control circuit shorted",
            "0449|EVAP vent valve circuit",
            "0450|EVAP pressure sensor circuit",
            "0451|EVAP pressure sensor range/performance",
            "0452|EVAP pressure sensor circuit low",
            "0453|EVAP pressure sensor circuit high",
            "0454|EVAP pressure sensor circuit intermittent",
            "0455|EVAP large leak (check the gas cap)",
            "0456|EVAP very small leak",
            "0457|EVAP leak: gas cap loose or off",
            "0458|EVAP purge valve circuit low",
            "0459|EVAP purge valve circuit high",
            "0460|Fuel level sensor circuit",
            "0461|Fuel level sensor range/performance",
            "0462|Fuel level sensor circuit low",
            "0463|Fuel level sensor circuit high",
            "0464|Fuel level sensor circuit intermittent",
            "0465|EVAP purge flow sensor circuit",
            "0466|EVAP purge flow sensor range/performance",
            "0467|EVAP purge flow sensor circuit low",
            "0468|EVAP purge flow sensor circuit high",
            "0480|Cooling fan 1 control circuit",
            "0481|Cooling fan 2 control circuit",
            "0482|Cooling fan 3 control circuit",
            "0483|Cooling fan check failed",
            "0484|Cooling fan circuit overcurrent",
            "0485|Cooling fan power/ground circuit");

        // ---- P05xx: speed, idle, auxiliary inputs; P06xx: computer and outputs ----
        rows(
            "0500|Vehicle speed sensor circuit",
            "0501|Vehicle speed sensor range/performance",
            "0502|Vehicle speed sensor circuit low",
            "0503|Vehicle speed sensor intermittent",
            "0505|Idle control system",
            "0506|Idle speed lower than expected",
            "0507|Idle speed higher than expected",
            "0508|Idle air control circuit low",
            "0509|Idle air control circuit high",
            "0510|Closed throttle position switch",
            "0511|Idle air control circuit",
            "0512|Starter request circuit",
            "0513|Wrong immobilizer key",
            "0519|Idle air control performance",
            "0520|Oil pressure sensor/switch circuit",
            "0521|Oil pressure sensor range/performance",
            "0522|Oil pressure sensor circuit low",
            "0523|Oil pressure sensor circuit high",
            "0524|Engine oil pressure too low",
            "0526|Cooling fan speed sensor circuit",
            "0530|A/C refrigerant pressure sensor circuit",
            "0531|A/C refrigerant pressure sensor range/performance",
            "0532|A/C refrigerant pressure sensor circuit low",
            "0533|A/C refrigerant pressure sensor circuit high",
            "0534|A/C refrigerant charge loss",
            "0550|Power steering pressure sensor circuit",
            "0551|Power steering pressure sensor range/performance",
            "0552|Power steering pressure sensor circuit low",
            "0553|Power steering pressure sensor circuit high",
            "0560|System voltage",
            "0561|System voltage unstable",
            "0562|System voltage low",
            "0563|System voltage high",
            "0564|Cruise control multi-function input circuit",
            "0565|Cruise control ON signal",
            "0566|Cruise control OFF signal",
            "0567|Cruise control RESUME signal",
            "0568|Cruise control SET signal",
            "0571|Brake switch A circuit (cruise)",
            "0572|Brake switch A circuit low",
            "0573|Brake switch A circuit high",
            "0600|Serial communication link",
            "0601|Engine computer memory checksum error",
            "0602|Engine computer programming error",
            "0603|Engine computer keep-alive memory error",
            "0604|Engine computer RAM error",
            "0605|Engine computer ROM error",
            "0606|Engine computer processor fault",
            "0607|Engine computer performance",
            "0608|Vehicle speed output A circuit",
            "0609|Vehicle speed output B circuit",
            "0610|Engine computer vehicle options error",
            "0615|Starter relay circuit",
            "0616|Starter relay circuit low",
            "0617|Starter relay circuit high",
            "0620|Generator control circuit",
            "0621|Generator lamp L control circuit",
            "0622|Generator field F control circuit",
            "0630|VIN not programmed",
            "0633|Immobilizer key not programmed",
            "0638|Throttle actuator range/performance, bank 1",
            "0645|A/C clutch relay circuit",
            "0646|A/C clutch relay circuit low",
            "0647|A/C clutch relay circuit high",
            "0650|Check engine lamp circuit",
            "0654|Engine RPM output circuit",
            "0655|Engine hot lamp output circuit",
            "0656|Fuel level output circuit",
            "0660|Intake manifold tuning valve circuit",
            "0661|Intake manifold tuning valve circuit low",
            "0662|Intake manifold tuning valve circuit high",
            "0685|Engine computer power relay circuit",
            "0686|Engine computer power relay circuit low",
            "0687|Engine computer power relay circuit high",
            "0691|Cooling fan 1 control circuit low",
            "0692|Cooling fan 1 control circuit high",
            "0693|Cooling fan 2 control circuit low",
            "0694|Cooling fan 2 control circuit high");

        // ---- P07xx-P09xx: automatic transmission (4L60E: 0711-0727, 0731-0734, 0741-0744, 0746-0748, 0751-0759, 0894, 0962-0977) ----
        rows(
            "0700|Transmission control system (see transmission codes)",
            "0701|Transmission control system range/performance",
            "0702|Transmission control system electrical",
            "0703|Brake switch B circuit",
            "0704|Clutch switch input circuit",
            "0705|Transmission range sensor circuit (PRNDL)",
            "0706|Transmission range sensor range/performance",
            "0707|Transmission range sensor circuit low",
            "0708|Transmission range sensor circuit high",
            "0709|Transmission range sensor circuit intermittent",
            "0710|Trans fluid temp sensor circuit",
            "0711|Trans fluid temp sensor range/performance",
            "0712|Trans fluid temp sensor circuit low",
            "0713|Trans fluid temp sensor circuit high",
            "0714|Trans fluid temp sensor circuit intermittent",
            "0715|Input/turbine speed sensor circuit",
            "0716|Input/turbine speed sensor range/performance",
            "0717|Input/turbine speed sensor no signal",
            "0718|Input/turbine speed sensor intermittent",
            "0719|Brake switch B circuit low",
            "0720|Output speed sensor circuit",
            "0721|Output speed sensor range/performance",
            "0722|Output speed sensor no signal",
            "0723|Output speed sensor intermittent",
            "0724|Brake switch B circuit high",
            "0725|Engine speed input circuit (transmission)",
            "0726|Engine speed input range/performance (transmission)",
            "0727|Engine speed input no signal (transmission)",
            "0728|Engine speed input intermittent (transmission)",
            "0729|Incorrect gear ratio, 6th",
            "0730|Incorrect gear ratio",
            "0731|Incorrect gear ratio, 1st",
            "0732|Incorrect gear ratio, 2nd",
            "0733|Incorrect gear ratio, 3rd",
            "0734|Incorrect gear ratio, 4th",
            "0735|Incorrect gear ratio, 5th",
            "0736|Incorrect gear ratio, reverse",
            "0740|Torque converter clutch circuit",
            "0741|Torque converter clutch stuck off / not locking",
            "0742|Torque converter clutch stuck on",
            "0743|Torque converter clutch circuit electrical",
            "0744|Torque converter clutch circuit intermittent",
            "0745|Pressure control solenoid A",
            "0746|Pressure control solenoid A performance or stuck off",
            "0747|Pressure control solenoid A stuck on",
            "0748|Pressure control solenoid A electrical",
            "0749|Pressure control solenoid A intermittent",
            "0750|Shift solenoid A",
            "0751|Shift solenoid A performance or stuck off",
            "0752|Shift solenoid A stuck on",
            "0753|Shift solenoid A electrical",
            "0754|Shift solenoid A intermittent",
            "0755|Shift solenoid B",
            "0756|Shift solenoid B performance or stuck off",
            "0757|Shift solenoid B stuck on",
            "0758|Shift solenoid B electrical",
            "0759|Shift solenoid B intermittent",
            "0760|Shift solenoid C",
            "0761|Shift solenoid C performance or stuck off",
            "0762|Shift solenoid C stuck on",
            "0763|Shift solenoid C electrical",
            "0764|Shift solenoid C intermittent",
            "0765|Shift solenoid D",
            "0766|Shift solenoid D performance or stuck off",
            "0767|Shift solenoid D stuck on",
            "0768|Shift solenoid D electrical",
            "0769|Shift solenoid D intermittent",
            "0770|Shift solenoid E",
            "0775|Pressure control solenoid B",
            "0776|Pressure control solenoid B performance or stuck off",
            "0777|Pressure control solenoid B stuck on",
            "0778|Pressure control solenoid B electrical",
            "0780|Shift problem",
            "0781|1-2 shift problem",
            "0782|2-3 shift problem",
            "0783|3-4 shift problem",
            "0784|4-5 shift problem",
            "0785|Shift/timing solenoid",
            "0786|Shift/timing solenoid range/performance",
            "0787|Shift/timing solenoid low",
            "0788|Shift/timing solenoid high",
            "0790|Normal/performance mode switch circuit",
            "0791|Intermediate shaft speed sensor circuit",
            "0792|Intermediate shaft speed sensor range/performance",
            "0793|Intermediate shaft speed sensor no signal",
            "0801|Reverse inhibit control circuit",
            "0803|1-4 upshift (skip shift) solenoid circuit",
            "0804|1-4 upshift (skip shift) lamp circuit",
            "0830|Clutch pedal switch A circuit",
            "0840|Trans fluid pressure sensor A circuit",
            "0841|Trans fluid pressure sensor A range/performance",
            "0842|Trans fluid pressure sensor A circuit low",
            "0843|Trans fluid pressure sensor A circuit high",
            "0845|Trans fluid pressure sensor B circuit",
            "0846|Trans fluid pressure sensor B range/performance",
            "0847|Trans fluid pressure sensor B circuit low",
            "0848|Trans fluid pressure sensor B circuit high",
            "0850|Park/neutral switch input circuit",
            "0851|Park/neutral switch input circuit low",
            "0852|Park/neutral switch input circuit high",
            "0853|Drive switch input circuit",
            "0894|Transmission component slipping",
            "0895|Shift time too short",
            "0896|Shift time too long",
            "0897|Trans fluid deteriorated",
            "0898|Transmission control output low (to engine computer)",
            "0899|Transmission control output high (to engine computer)",
            "0960|Pressure control solenoid A control circuit",
            "0961|Pressure control solenoid A control range/performance",
            "0962|Pressure control solenoid A control circuit low",
            "0963|Pressure control solenoid A control circuit high",
            "0964|Pressure control solenoid B control circuit",
            "0965|Pressure control solenoid B control range/performance",
            "0966|Pressure control solenoid B control circuit low",
            "0967|Pressure control solenoid B control circuit high",
            "0973|Shift solenoid A control circuit low",
            "0974|Shift solenoid A control circuit high",
            "0976|Shift solenoid B control circuit low",
            "0977|Shift solenoid B control circuit high",
            "0979|Shift solenoid C control circuit low",
            "0980|Shift solenoid C control circuit high",
            "0982|Shift solenoid D control circuit low",
            "0983|Shift solenoid D control circuit high");

        // ---- P2xxx: the common SAE-defined ones ----
        rows(
            "2096|Post-catalyst fuel trim too lean, bank 1",
            "2097|Post-catalyst fuel trim too rich, bank 1",
            "2098|Post-catalyst fuel trim too lean, bank 2",
            "2099|Post-catalyst fuel trim too rich, bank 2",
            "2100|Throttle actuator motor circuit",
            "2101|Throttle actuator motor range/performance",
            "2102|Throttle actuator motor circuit low",
            "2103|Throttle actuator motor circuit high",
            "2104|Throttle actuator system: forced idle",
            "2105|Throttle actuator system: forced engine shutdown",
            "2106|Throttle actuator system: forced limited power",
            "2107|Throttle actuator control module processor",
            "2108|Throttle actuator control module performance",
            "2110|Throttle actuator system: forced limited RPM",
            "2111|Throttle actuator stuck open",
            "2112|Throttle actuator stuck closed",
            "2118|Throttle actuator motor current range/performance",
            "2119|Throttle closed position performance",
            "2122|Pedal position sensor D circuit low",
            "2123|Pedal position sensor D circuit high",
            "2127|Pedal position sensor E circuit low",
            "2128|Pedal position sensor E circuit high",
            "2135|Throttle position sensors A and B do not agree",
            "2138|Pedal position sensors D and E do not agree",
            "2176|Throttle minimum stop position not learned",
            "2177|Fuel system too lean off idle, bank 1",
            "2178|Fuel system too rich off idle, bank 1",
            "2179|Fuel system too lean off idle, bank 2",
            "2180|Fuel system too rich off idle, bank 2",
            "2187|Fuel system too lean at idle, bank 1",
            "2188|Fuel system too rich at idle, bank 1",
            "2189|Fuel system too lean at idle, bank 2",
            "2190|Fuel system too rich at idle, bank 2",
            "2195|O2 sensor stuck lean, bank 1 sensor 1",
            "2196|O2 sensor stuck rich, bank 1 sensor 1",
            "2197|O2 sensor stuck lean, bank 2 sensor 1",
            "2198|O2 sensor stuck rich, bank 2 sensor 1",
            "2227|Barometric pressure sensor range/performance",
            "2228|Barometric pressure sensor circuit low",
            "2229|Barometric pressure sensor circuit high",
            "2270|O2 sensor stuck lean, bank 1 sensor 2",
            "2271|O2 sensor stuck rich, bank 1 sensor 2",
            "2272|O2 sensor stuck lean, bank 2 sensor 2",
            "2273|O2 sensor stuck rich, bank 2 sensor 2",
            "2300|Ignition coil A primary circuit low",
            "2301|Ignition coil A primary circuit high",
            "2303|Ignition coil B primary circuit low",
            "2304|Ignition coil B primary circuit high",
            "2306|Ignition coil C primary circuit low",
            "2307|Ignition coil C primary circuit high",
            "2309|Ignition coil D primary circuit low",
            "2310|Ignition coil D primary circuit high",
            "2610|Engine computer internal off-timer performance");

        // ---- GM only, 1999-2003 GM trucks (Silverado/Sierra): P1xxx are maker-specific, so these apply to GM only ----
        String[] gmRows = {
            "1133|O2 sensor insufficient switching, bank 1 sensor 1",
            "1134|O2 sensor transition time ratio, bank 1 sensor 1",
            "1153|O2 sensor insufficient switching, bank 2 sensor 1",
            "1154|O2 sensor transition time ratio, bank 2 sensor 1",
            "1171|Fuel system lean during acceleration",
            "1258|Engine coolant overtemperature, protection mode active",
            "1345|Crank and cam position signals do not match",
            "1404|EGR valve closed-position error",
            "1441|EVAP flow during non-purge",
            "1810|Trans fluid pressure switch circuit",
            "1811|Trans maximum adapt and long shift",
            "1860|Torque converter clutch PWM solenoid circuit",
            "1870|Transmission component slipping"};
        for (String r : gmRows) row(GM, r);
    }
}
