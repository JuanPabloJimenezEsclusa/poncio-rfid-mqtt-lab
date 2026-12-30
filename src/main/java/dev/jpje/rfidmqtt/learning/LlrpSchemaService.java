package dev.jpje.rfidmqtt.learning;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.jpje.rfidmqtt.llrp.RoSpecState;
import dev.jpje.rfidmqtt.llrp.RoSpecStateMachine;

/**
 * Machine-readable LLRP 1.0.1 schema for the teaching tools: header, messages, ROSpec parameter
 * tree, TV report fields and the ROSpec state machine. No network access: pure description.
 */
public class LlrpSchemaService {

  private static final String HOST_TO_READER = "host → reader";
  private static final String READER_TO_HOST = "reader → host";
  private static final String ROSPEC_ID_FIELD = "ROSpecID";
  private static final String DELETE_ROSPEC_NAME = "DELETE_ROSPEC";

  public record FieldSpec(String name, int bits, String encoding, String description) {
  }

  public record TvSpec(int type, String name, int bytes, String description) {
  }

  public record ParamSpec(int type, String name, String encoding, String summary,
                          List<FieldSpec> fields, List<ParamSpec> children) {

    public ParamSpec {
      fields = fields == null ? List.of() : List.copyOf(fields);
      children = children == null ? List.of() : List.copyOf(children);
    }
  }

  public record MessageSpec(int type, String name, String direction, String summary,
                            Integer requestType) {
  }

  public record Transition(String command, int messageType, String from, String to) {
  }

  public record StateMachine(String initialState, List<String> states,
                             List<Transition> transitions,
                             Map<String, List<String>> legalCommands,
                             Map<String, List<String>> illegalHints) {

    public StateMachine {
      states = states == null ? List.of() : List.copyOf(states);
      transitions = transitions == null ? List.of() : List.copyOf(transitions);
      legalCommands = copyCommands(legalCommands);
      illegalHints = copyCommands(illegalHints);
    }

    private static Map<String, List<String>> copyCommands(final Map<String, List<String>> commands) {
      if (commands == null) {
        return Map.of();
      }
      final Map<String, List<String>> copy = new LinkedHashMap<>();
      commands.forEach((key, value) -> copy.put(key, value == null ? List.of() : List.copyOf(value)));
      return Map.copyOf(copy);
    }

    @Override
    public Map<String, List<String>> legalCommands() {
      return Map.copyOf(legalCommands);
    }

    @Override
    public Map<String, List<String>> illegalHints() {
      return Map.copyOf(illegalHints);
    }
  }

  public record Schema(String protocol, List<FieldSpec> header, List<MessageSpec> messages,
                       List<ParamSpec> parameters, List<TvSpec> reportTvFields,
                       StateMachine roSpecStateMachine, List<String> lifecycle) {

    public Schema {
      header = header == null ? List.of() : List.copyOf(header);
      messages = messages == null ? List.of() : List.copyOf(messages);
      parameters = parameters == null ? List.of() : List.copyOf(parameters);
      reportTvFields = reportTvFields == null ? List.of() : List.copyOf(reportTvFields);
      lifecycle = lifecycle == null ? List.of() : List.copyOf(lifecycle);
    }
  }

  public Schema schema() {
    return new Schema(
        "LLRP 1.0.1",
        header(),
        messages(),
        List.of(roSpec(), roBoundarySpec(), aiSpec(), inventoryParameterSpec(),
            roReportSpec(), tagReportContentSelector(), tagReportData(), llrpStatus()),
        reportTvFields(),
        stateMachine(),
        List.of(DELETE_ROSPEC_NAME, "ADD_ROSPEC", "ENABLE_ROSPEC", "START_ROSPEC",
            "STOP_ROSPEC", "DISABLE_ROSPEC", DELETE_ROSPEC_NAME));
  }

  private static List<FieldSpec> header() {
    return List.of(
        new FieldSpec("Reserved", 3, "u3", "Debe viajar a cero"),
        new FieldSpec("Version", 3, "u3", "Versión LLRP; 1 = LLRP 1.0.1"),
        new FieldSpec("MessageType", 10, "u10", "Identifica el mensaje (20 = ADD_ROSPEC, 61 = RO_ACCESS_REPORT...)"),
        new FieldSpec("Length", 32, "u32", "Bytes totales del mensaje, cabecera incluida"),
        new FieldSpec("MessageId", 32, "u32", "Casa cada petición con su respuesta; 0 en mensajes no solicitados"));
  }

  private static List<MessageSpec> messages() {
    final List<MessageSpec> out = new ArrayList<>();
    out.add(new MessageSpec(CLOSE_CONNECTION_RESPONSE, "CLOSE_CONNECTION_RESPONSE", READER_TO_HOST,
        "Respuesta a CLOSE_CONNECTION con LLRPStatus", CLOSE_CONNECTION));
    out.add(new MessageSpec(CLOSE_CONNECTION, "CLOSE_CONNECTION", HOST_TO_READER,
        "Pide cerrar la sesión LLRP de forma ordenada", null));
    out.add(new MessageSpec(ADD_ROSPEC, "ADD_ROSPEC", HOST_TO_READER,
        "Añade una ROSpec completa en un parámetro TLV ROSpec (177); nace DISABLED", null));
    out.add(new MessageSpec(DELETE_ROSPEC, DELETE_ROSPEC_NAME, HOST_TO_READER,
        "Borra una ROSpec por ROSpecID; 0 borra todas", null));
    out.add(new MessageSpec(START_ROSPEC, "START_ROSPEC", HOST_TO_READER,
        "Arranca el inventario: INACTIVE → ACTIVE", null));
    out.add(new MessageSpec(STOP_ROSPEC, "STOP_ROSPEC", HOST_TO_READER,
        "Detiene el inventario: ACTIVE → INACTIVE", null));
    out.add(new MessageSpec(ENABLE_ROSPEC, "ENABLE_ROSPEC", HOST_TO_READER,
        "Habilita la ROSpec: DISABLED → INACTIVE", null));
    out.add(new MessageSpec(DISABLE_ROSPEC, "DISABLE_ROSPEC", HOST_TO_READER,
        "Deshabilita la ROSpec: INACTIVE → DISABLED", null));
    out.add(new MessageSpec(ADD_ROSPEC_RESPONSE, "ADD_ROSPEC_RESPONSE", READER_TO_HOST,
        "LLRPStatus de ADD_ROSPEC (M_Success o M_FieldError si el ROSpecID existe)", ADD_ROSPEC));
    out.add(new MessageSpec(DELETE_ROSPEC_RESPONSE, "DELETE_ROSPEC_RESPONSE", READER_TO_HOST,
        "LLRPStatus de DELETE_ROSPEC", DELETE_ROSPEC));
    out.add(new MessageSpec(START_ROSPEC_RESPONSE, "START_ROSPEC_RESPONSE", READER_TO_HOST,
        "LLRPStatus de START_ROSPEC", START_ROSPEC));
    out.add(new MessageSpec(STOP_ROSPEC_RESPONSE, "STOP_ROSPEC_RESPONSE", READER_TO_HOST,
        "LLRPStatus de STOP_ROSPEC", STOP_ROSPEC));
    out.add(new MessageSpec(ENABLE_ROSPEC_RESPONSE, "ENABLE_ROSPEC_RESPONSE", READER_TO_HOST,
        "LLRPStatus de ENABLE_ROSPEC", ENABLE_ROSPEC));
    out.add(new MessageSpec(DISABLE_ROSPEC_RESPONSE, "DISABLE_ROSPEC_RESPONSE", READER_TO_HOST,
        "LLRPStatus de DISABLE_ROSPEC", DISABLE_ROSPEC));
    out.add(new MessageSpec(RO_ACCESS_REPORT, "RO_ACCESS_REPORT", READER_TO_HOST,
        "Informe de inventario: uno o más TagReportData (TLV 240)", null));
    out.add(new MessageSpec(KEEPALIVE, "KEEPALIVE", READER_TO_HOST,
        "Latido del lector; el host responde KEEPALIVE_ACK con el mismo MessageId", null));
    out.add(new MessageSpec(READER_EVENT_NOTIFICATION, "READER_EVENT_NOTIFICATION", READER_TO_HOST,
        "Evento del lector; al conectar anuncia ConnectionAttemptEvent = Success", null));
    out.add(new MessageSpec(KEEPALIVE_ACK, "KEEPALIVE_ACK", HOST_TO_READER,
        "Confirma un KEEPALIVE", KEEPALIVE));
    out.add(new MessageSpec(ERROR_MESSAGE, "ERROR_MESSAGE", "both",
        "Error genérico con LLRPStatus; también se usa para mensajes no soportados", null));
    return out;
  }

  private static List<TvSpec> reportTvFields() {
    return List.of(
        new TvSpec(TV_EPC_96, "EPC-96", 12, "EPC de 96 bits del tag leído"),
        new TvSpec(TV_ROSPEC_ID, ROSPEC_ID_FIELD, 4, "ROSpec que produjo la lectura"),
        new TvSpec(TV_ANTENNA_ID, "AntennaID", 2, "Antena que vio el tag (1..N)"),
        new TvSpec(TV_PEAK_RSSI, "PeakRSSI", 1, "Potencia de señal en dBm (entero con signo)"),
        new TvSpec(TV_FIRST_SEEN_UTC, "FirstSeenTimestampUTC", 8, "Primera vez visto en microsegundos UTC"),
        new TvSpec(TV_TAG_SEEN_COUNT, "TagSeenCount", 2, "Veces visto el tag en la ronda"));
  }

  private static ParamSpec roSpec() {
    return new ParamSpec(P_ROSPEC, "ROSpec", "TLV",
        "Receta completa de una sesión de inventario. Contiene frontera temporal, AISpecs y reporte.",
        List.of(
            new FieldSpec(ROSPEC_ID_FIELD, 32, "u32", "Identificador único de la ROSpec dentro del lector"),
            new FieldSpec("Priority", 8, "u8", "Prioridad relativa entre ROSpecs (0 = normal)"),
            new FieldSpec("CurrentState", 8, "u8", "Estado actual: 0 = DISABLED, 1 = INACTIVE, 2 = ACTIVE")),
        List.of(roBoundarySpec(), aiSpec(), roReportSpec()));
  }

  private static ParamSpec roBoundarySpec() {
    return new ParamSpec(P_RO_BOUNDARY_SPEC, "ROBoundarySpec", "TLV",
        "Cuándo empieza y termina la ROSpec completa.",
        List.of(),
        List.of(
            new ParamSpec(P_ROSPEC_START_TRIGGER, "ROSpecStartTrigger", "TLV",
                "Define el disparador de inicio de la ROSpec.",
                List.of(new FieldSpec("ROSpecStartTriggerType", 8, "u8",
                    "0 = Null (el host manda START_ROSPEC), 1 = Immediate, 2 = Periodic, ...")),
                List.of()),
            new ParamSpec(P_ROSPEC_STOP_TRIGGER, "ROSpecStopTrigger", "TLV",
                "Define el disparador de fin de la ROSpec.",
                List.of(
                    new FieldSpec("ROSpecStopTriggerType", 8, "u8",
                        "0 = Null (el host manda STOP_ROSPEC), 1 = Duration, ..."),
                    new FieldSpec("DurationTriggerValue", 32, "u32",
                        "Milisegundos cuando el tipo es Duration; 0 si es Null")),
                List.of())));
  }

  private static ParamSpec aiSpec() {
    return new ParamSpec(P_AISPEC, "AISpec", "TLV",
        "Qué antenas inventaría la ROSpec y con qué parámetros de inventario.",
        List.of(
            new FieldSpec("AntennaCount", 16, "u16", "Número de antenas enumeradas a continuación"),
            new FieldSpec("AntennaIDs", 16, "u16[]", "IDs de antena; un único valor 0 significa todas")),
        List.of(
            new ParamSpec(P_AISPEC_STOP_TRIGGER, "AISpecStopTrigger", "TLV",
                "Cuándo termina esta AISpec.",
                List.of(
                    new FieldSpec("AISpecStopTriggerType", 8, "u8",
                        "0 = Null, 1 = Duration, 2 = GPI, 3 = Tag observation, ..."),
                    new FieldSpec("DurationTriggerValue", 32, "u32",
                        "Milisegundos cuando el tipo es Duration")),
                List.of()),
            inventoryParameterSpec()));
  }

  private static ParamSpec inventoryParameterSpec() {
    return new ParamSpec(P_INVENTORY_PARAMETER_SPEC, "InventoryParameterSpec", "TLV",
        "Parámetros de inventario para las antenas de la AISpec.",
        List.of(
            new FieldSpec("InventoryParameterSpecID", 16, "u16", "ID local del conjunto de parámetros"),
            new FieldSpec("ProtocolID", 8, "u8", "1 = EPCglobal Class-1 Gen-2 (C1G2), 2 = ISO 18000-6B")),
        List.of());
  }

  private static ParamSpec roReportSpec() {
    return new ParamSpec(P_RO_REPORT_SPEC, "ROReportSpec", "TLV",
        "Cuándo el lector manda un RO_ACCESS_REPORT y qué incluye cada TagReportData.",
        List.of(
            new FieldSpec("ROReportTrigger", 8, "u8",
                "0 = None, 1 = upon N tags or end of AISpec, 2 = upon N tags, 3 = end of AISpec, 4 = Periodic"),
            new FieldSpec("N", 16, "u16", "Número de tags/lecturas por informe cuando el disparador lo usa")),
        List.of(tagReportContentSelector()));
  }

  private static ParamSpec tagReportContentSelector() {
    return new ParamSpec(P_TAG_REPORT_CONTENT_SELECTOR, "TagReportContentSelector", "TLV",
        "Máscara de bits que decide qué campos opcionales viajan en TagReportData.",
        List.of(
            new FieldSpec(ROSPEC_ID_FIELD, 1, "bit 0x1000", "Incluye el TV ROSpecID en el informe"),
            new FieldSpec("AntennaID", 1, "bit 0x0800", "Incluye AntennaID (el laboratorio usa 0x1000|0x0400|0x0200|0x0080)"),
            new FieldSpec("PeakRSSI", 1, "bit 0x0400", "Incluye PeakRSSI"),
            new FieldSpec("FirstSeenTimestampUTC", 1, "bit 0x0200", "Incluye la primera vez visto"),
            new FieldSpec("TagSeenCount", 1, "bit 0x0080", "Incluye el contador de veces visto")),
        List.of());
  }

  private static ParamSpec tagReportData() {
    return new ParamSpec(P_TAG_REPORT_DATA, "TagReportData", "TLV",
        "Una observación de tag; contiene parámetros TV o EPCData (TLV 241).",
        List.of(),
        List.of(
            new ParamSpec(TV_EPC_96, "EPC-96 (TV)", "TV",
                "EPC de 96 bits (12 bytes) cuando el EPC cabe en 96 bits.",
                List.of(), List.of()),
            new ParamSpec(TV_ROSPEC_ID, "ROSpecID (TV)", "TV",
                "ROSpecID de 4 bytes que produjo la lectura.", List.of(), List.of()),
            new ParamSpec(TV_TAG_SEEN_COUNT, "TagSeenCount (TV)", "TV",
                "Contador de 2 bytes de veces visto.", List.of(), List.of())));
  }

  private static ParamSpec llrpStatus() {
    return new ParamSpec(P_LLRP_STATUS, "LLRPStatus", "TLV",
        "Resultado de una petición: código y texto opcional.",
        List.of(
            new FieldSpec("StatusCode", 16, "u16", "0 = M_Success, 101 = M_FieldError, 108 = M_UnsupportedMessage"),
            new FieldSpec("ErrorDescription", 16, "u16 + UTF-8", "Longitud y texto de error")),
        List.of());
  }

  private static StateMachine stateMachine() {
    final List<Transition> transitions = new ArrayList<>();
    RoSpecStateMachine.allowedFrom().forEach((command, fromStates) -> {
      final RoSpecState target = RoSpecStateMachine.targets().get(command);
      fromStates.forEach(from -> transitions.add(
          new Transition(RoSpecStateMachine.commandName(command), command, from.name(), target.name())));
    });
    final Map<String, List<String>> legal = new LinkedHashMap<>();
    final Map<String, List<String>> hints = new LinkedHashMap<>();
    for (final RoSpecState state : RoSpecState.values()) {
      legal.put(state.name(), RoSpecStateMachine.legalCommands(state));
    }
    hints.put("DISABLED", List.of("ADD_ROSPEC crea la ROSpec en DISABLED",
        "Solo ENABLE_ROSPEC es legal; START/STOP/DISABLE devuelven M_FieldError"));
    hints.put("INACTIVE", List.of("START_ROSPEC pasa a ACTIVE y empieza a emitir RO_ACCESS_REPORT",
        "DISABLE_ROSPEC vuelve a DISABLED; ENABLE/STOP no son legales"));
    hints.put("ACTIVE", List.of("STOP_ROSPEC vuelve a INACTIVE",
        "START/ENABLE/DISABLE devuelven M_FieldError mientras está activo"));
    return new StateMachine(RoSpecStateMachine.initial().name(),
        java.util.Arrays.stream(RoSpecState.values()).map(Enum::name).toList(),
        transitions, legal, hints);
  }
}
