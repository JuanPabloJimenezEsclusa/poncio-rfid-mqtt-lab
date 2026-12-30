package dev.jpje.rfidmqtt.learning;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decodes an LLRP frame into its header fields and TLV/TV parameter tree so a human
 * can compare the bytes on the wire with the tables of the LLRP 2.0 specification.
 */
public class LlrpLearningService {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();

  private static final Map<Integer, String> MESSAGE_NAMES = Map.ofEntries(
      Map.entry(GET_SUPPORTED_VERSION, "GET_SUPPORTED_VERSION"),
      Map.entry(GET_SUPPORTED_VERSION_RESPONSE, "GET_SUPPORTED_VERSION_RESPONSE"),
      Map.entry(SET_PROTOCOL_VERSION, "SET_PROTOCOL_VERSION"),
      Map.entry(SET_PROTOCOL_VERSION_RESPONSE, "SET_PROTOCOL_VERSION_RESPONSE"),
      Map.entry(SET_READER_CONFIG, "SET_READER_CONFIG"),
      Map.entry(SET_READER_CONFIG_RESPONSE, "SET_READER_CONFIG_RESPONSE"),
      Map.entry(CLOSE_CONNECTION_RESPONSE, "CLOSE_CONNECTION_RESPONSE"),
      Map.entry(CLOSE_CONNECTION, "CLOSE_CONNECTION"),
      Map.entry(ADD_ROSPEC, "ADD_ROSPEC"),
      Map.entry(DELETE_ROSPEC, "DELETE_ROSPEC"),
      Map.entry(START_ROSPEC, "START_ROSPEC"),
      Map.entry(STOP_ROSPEC, "STOP_ROSPEC"),
      Map.entry(ENABLE_ROSPEC, "ENABLE_ROSPEC"),
      Map.entry(DISABLE_ROSPEC, "DISABLE_ROSPEC"),
      Map.entry(ADD_ROSPEC_RESPONSE, "ADD_ROSPEC_RESPONSE"),
      Map.entry(DELETE_ROSPEC_RESPONSE, "DELETE_ROSPEC_RESPONSE"),
      Map.entry(START_ROSPEC_RESPONSE, "START_ROSPEC_RESPONSE"),
      Map.entry(STOP_ROSPEC_RESPONSE, "STOP_ROSPEC_RESPONSE"),
      Map.entry(ENABLE_ROSPEC_RESPONSE, "ENABLE_ROSPEC_RESPONSE"),
      Map.entry(DISABLE_ROSPEC_RESPONSE, "DISABLE_ROSPEC_RESPONSE"),
      Map.entry(RO_ACCESS_REPORT, "RO_ACCESS_REPORT"),
      Map.entry(KEEPALIVE, "KEEPALIVE"),
      Map.entry(READER_EVENT_NOTIFICATION, "READER_EVENT_NOTIFICATION"),
      Map.entry(KEEPALIVE_ACK, "KEEPALIVE_ACK"),
      Map.entry(ERROR_MESSAGE, "ERROR_MESSAGE"));

  private static final Map<Integer, String> PARAM_NAMES = Map.ofEntries(
      Map.entry(P_UTC_TIMESTAMP, "UTCTimestamp"),
      Map.entry(P_ROSPEC, "ROSpec"),
      Map.entry(P_RO_BOUNDARY_SPEC, "ROBoundarySpec"),
      Map.entry(P_ROSPEC_START_TRIGGER, "ROSpecStartTrigger"),
      Map.entry(P_ROSPEC_STOP_TRIGGER, "ROSpecStopTrigger"),
      Map.entry(P_AISPEC, "AISpec"),
      Map.entry(P_AISPEC_STOP_TRIGGER, "AISpecStopTrigger"),
      Map.entry(P_INVENTORY_PARAMETER_SPEC, "InventoryParameterSpec"),
      Map.entry(P_ANTENNA_CONFIGURATION, "AntennaConfiguration"),
      Map.entry(P_RF_TRANSMITTER, "RFTransmitter"),
      Map.entry(P_RO_REPORT_SPEC, "ROReportSpec"),
      Map.entry(P_TAG_REPORT_CONTENT_SELECTOR, "TagReportContentSelector"),
      Map.entry(P_TAG_REPORT_DATA, "TagReportData"),
      Map.entry(P_EPC_DATA, "EPCData"),
      Map.entry(P_READER_EVENT_NOTIFICATION_DATA, "ReaderEventNotificationData"),
      Map.entry(P_CONNECTION_ATTEMPT_EVENT, "ConnectionAttemptEvent"),
      Map.entry(P_LLRP_STATUS, "LLRPStatus"),
      Map.entry(P_C1G2_INVENTORY_COMMAND, "C1G2InventoryCommand"),
      Map.entry(P_C1G2_FILTER, "C1G2Filter"),
      Map.entry(P_C1G2_TAG_INVENTORY_MASK, "C1G2TagInventoryMask"),
      Map.entry(P_C1G2_TAG_INVENTORY_STATE_UNAWARE_FILTER_ACTION,
          "C1G2TagInventoryStateUnawareFilterAction"));

  private static final Set<Integer> CONTAINERS = Set.of(
      P_ROSPEC, P_RO_BOUNDARY_SPEC, P_AISPEC, P_RO_REPORT_SPEC,
      P_TAG_REPORT_DATA, P_READER_EVENT_NOTIFICATION_DATA,
      P_INVENTORY_PARAMETER_SPEC, P_ANTENNA_CONFIGURATION,
      P_C1G2_INVENTORY_COMMAND, P_C1G2_FILTER);

  private static final Set<Integer> ROSPEC_ID_MESSAGES = Set.of(
      DELETE_ROSPEC, START_ROSPEC, STOP_ROSPEC, ENABLE_ROSPEC, DISABLE_ROSPEC);

  private static final Map<Integer, Integer> TV_LENGTHS = Map.of(
      TV_ANTENNA_ID, 2,
      TV_FIRST_SEEN_UTC, 8,
      TV_PEAK_RSSI, 1,
      TV_TAG_SEEN_COUNT, 2,
      TV_ROSPEC_ID, 4,
      TV_EPC_96, 12);

  private static final Map<Integer, String> TV_NAMES = Map.of(
      TV_ANTENNA_ID, "AntennaID",
      TV_FIRST_SEEN_UTC, "FirstSeenTimestampUTC",
      TV_PEAK_RSSI, "PeakRSSI",
      TV_TAG_SEEN_COUNT, "TagSeenCount",
      TV_ROSPEC_ID, "ROSpecID",
      TV_EPC_96, "EPC-96");

  public record HeaderField(String name, int startBit, int endBit, String binary, String value,
                            String description) {
  }

  public record Parameter(String kind, int type, String name, int offset, int length,
                          String valueHex, String summary, List<Parameter> children) {

    public Parameter {
      children = children == null ? List.of() : List.copyOf(children);
    }
  }

  public record LlrpExplanation(
      String input,
      String hex,
      int version,
      int messageType,
      String messageName,
      int messageId,
      int length,
      int actualLength,
      boolean lengthValid,
      boolean versionValid,
      List<HeaderField> header,
      String bodyHex,
      List<Parameter> parameters,
      List<String> warnings) {

    public LlrpExplanation {
      header = header == null ? List.of() : List.copyOf(header);
      parameters = parameters == null ? List.of() : List.copyOf(parameters);
      warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
  }

  public LlrpExplanation explain(final String rawHex) {
    if (rawHex == null) {
      throw new IllegalArgumentException("Indica una trama LLRP hexadecimal");
    }
    final String clean = rawHex.replaceAll("[\\s:]", "");
    if (!clean.matches("([0-9A-Fa-f]{2})+")) {
      throw new IllegalArgumentException("La trama LLRP debe ser hexadecimal y tener un número par de dígitos");
    }
    if (clean.length() < HEADER_LEN * 2) {
      throw new IllegalArgumentException("La cabecera LLRP ocupa 10 bytes (20 dígitos hexadecimales)");
    }
    final byte[] raw = HEX.parseHex(clean);
    final int first = ((raw[0] & 0xFF) << 8) | (raw[1] & 0xFF);
    final int version = (first >> 10) & 0x7;
    final int type = first & 0x3FF;
    final long declared = u32(raw, 2);
    final int id = (int) u32(raw, 6);
    final int actual = raw.length;
    final List<String> warnings = new ArrayList<>();
    final boolean versionValid = isValidVersionForMessage(version, type);
    final boolean lengthValid = declared == actual && declared >= HEADER_LEN && declared <= MAX_MESSAGE_LEN;
    if (!versionValid) {
      warnings.add("Versión LLRP " + version + " no válida para " + messageName(type)
          + "; la negociación usa la versión " + NEGOTIATION_VERSION + " y LLRP 2.0 usa la versión " + VERSION);
    }
    if (!lengthValid) {
      warnings.add("La longitud declarada (" + declared + ") no coincide con los bytes recibidos (" + actual + ")");
    }

    final List<HeaderField> header = headerFields(raw, first, version, type, declared, id);
    final byte[] body = actual > HEADER_LEN ? Arrays.copyOfRange(raw, HEADER_LEN, actual) : new byte[0];
    final List<Parameter> parameters = explainBody(type, body, warnings);
    return new LlrpExplanation(rawHex, HEX.formatHex(raw), version, type, messageName(type), id,
        (int) Math.min(declared, Integer.MAX_VALUE), actual, lengthValid, versionValid, header,
        HEX.formatHex(body), parameters, warnings);
  }

  private static List<HeaderField> headerFields(final byte[] raw, final int first, final int version,
                                                final int type, final long declared, final int id) {
    final String headerBits = "%16s".formatted(Integer.toBinaryString(first & 0xFFFF)).replace(' ', '0')
        + "%32s".formatted(Long.toBinaryString(u32(raw, 2))).replace(' ', '0')
        + "%32s".formatted(Long.toBinaryString(u32(raw, 6))).replace(' ', '0');
    return List.of(
        new HeaderField("Reservado", 0, 3, headerBits.substring(0, 3),
            String.valueOf(Integer.parseInt(headerBits.substring(0, 3), 2)), "Debe viajar a cero"),
        new HeaderField("Versión", 3, 6, headerBits.substring(3, 6), String.valueOf(version),
            "Versión del protocolo; 3 = LLRP 2.0, 2 = negociación, 1 = sesión inicial"),
        new HeaderField("Tipo", 6, 16, headerBits.substring(6, 16), String.valueOf(type),
            messageName(type)),
        new HeaderField("Longitud", 16, 48, headerBits.substring(16, 48), String.valueOf(declared),
            "Bytes totales, cabecera incluida"),
        new HeaderField("Message ID", 48, 80, headerBits.substring(48, 80), String.valueOf(id),
            "Casa cada petición con su respuesta"));
  }

  private static List<Parameter> explainBody(final int messageType, final byte[] body, final List<String> warnings) {
    if (body.length == 0) {
      return List.of();
    }
    if (messageType == SET_READER_CONFIG) {
      return explainSetReaderConfig(body, warnings);
    }
    if (messageType == SET_PROTOCOL_VERSION) {
      return List.of(new Parameter("U8", 0, "ProtocolVersion", 0, 1,
          HEX.formatHex(Arrays.copyOf(body, 1)), String.valueOf(body[0] & 0xFF), List.of()));
    }
    if (messageType == GET_SUPPORTED_VERSION_RESPONSE) {
      return explainSupportedVersionResponse(body, warnings);
    }
    if (ROSPEC_ID_MESSAGES.contains(messageType)) {
      return explainRoSpecId(body, warnings);
    }
    return parseMixed(body, 0, body.length, 0, warnings);
  }

  private static List<Parameter> explainSetReaderConfig(final byte[] body, final List<String> warnings) {
    final List<Parameter> out = new ArrayList<>();
    out.add(new Parameter("U8", 0, "ResetToFactoryDefault", 0, 1,
        HEX.formatHex(Arrays.copyOf(body, 1)), String.valueOf((body[0] & 0x80) != 0), List.of()));
    out.addAll(parseMixed(body, 1, body.length, 0, warnings));
    return out;
  }

  private static List<Parameter> explainSupportedVersionResponse(final byte[] body,
                                                                 final List<String> warnings) {
    if (body.length < 2) {
      warnings.add("GET_SUPPORTED_VERSION_RESPONSE necesita CurrentVersion y SupportedVersion");
      return List.of();
    }
    final List<Parameter> out = new ArrayList<>();
    out.add(new Parameter("U8", 0, "CurrentVersion", 0, 1,
        HEX.formatHex(Arrays.copyOfRange(body, 0, 1)), String.valueOf(body[0] & 0xFF), List.of()));
    out.add(new Parameter("U8", 0, "SupportedVersion", 1, 1,
        HEX.formatHex(Arrays.copyOfRange(body, 1, 2)), String.valueOf(body[1] & 0xFF), List.of()));
    if (body.length > 2) {
      out.addAll(parseMixed(body, 2, body.length, 0, warnings));
    }
    return out;
  }

  private static List<Parameter> explainRoSpecId(final byte[] body, final List<String> warnings) {
    if (body.length < 4) {
      warnings.add("El cuerpo de este mensaje debería contener un ROSpecID de 4 bytes");
      return List.of();
    }
    final long roSpecId = u32(body, 0);
    return List.of(new Parameter("U32", 0, "ROSpecID", 0, 4, HEX.formatHex(Arrays.copyOf(body, 4)),
        String.valueOf(roSpecId), List.of()));
  }

  private static List<Parameter> parseMixed(final byte[] data, final int from, final int to, final int depth, final List<String> warnings) {
    final List<Parameter> out = new ArrayList<>();
    int offset = from;
    while (offset < to) {
      final int first = data[offset] & 0xFF;
      if ((first & 0x80) != 0) {
        offset = parseTv(data, offset, to, out, warnings);
      } else {
        offset = parseTlv(data, offset, to, depth, out, warnings);
      }
      if (offset < 0) {
        break;
      }
    }
    return out;
  }

  private static int parseTv(final byte[] data, final int offset, final int to, final List<Parameter> out, final List<String> warnings) {
    final int tvType = data[offset] & 0x7F;
    final Integer valueLen = TV_LENGTHS.get(tvType);
    if (valueLen == null || offset + 1 + valueLen > to) {
      warnings.add("Parámetro TV desconocido o truncado en el offset " + offset);
      return -1;
    }
    final byte[] value = Arrays.copyOfRange(data, offset + 1, offset + 1 + valueLen);
    out.add(new Parameter("TV", tvType, TV_NAMES.getOrDefault(tvType, "TV-" + tvType), offset, 1 + valueLen,
        HEX.formatHex(value), summarizeTv(tvType, value), List.of()));
    return offset + 1 + valueLen;
  }

  private static int parseTlv(final byte[] data, final int offset, final int to, final int depth, final List<Parameter> out,
                              final List<String> warnings) {
    if (offset + 4 > to) {
      warnings.add("Cabecera TLV truncada en el offset " + offset);
      return -1;
    }
    final int type = u16(data, offset) & 0x3FF;
    final int len = u16(data, offset + 2);
    if (len < 4 || offset + len > to) {
      warnings.add("Parámetro TLV con longitud inválida en el offset " + offset);
      return -1;
    }
    final byte[] value = Arrays.copyOfRange(data, offset + 4, offset + len);
    List<Parameter> children = List.of();
    if (CONTAINERS.contains(type) && depth < 6) {
      children = containerChildren(type, value, depth, warnings);
    }
    out.add(new Parameter("TLV", type, PARAM_NAMES.getOrDefault(type, "TLV-" + type), offset, len,
        HEX.formatHex(value), summarizeTlv(type, value), children));
    return offset + len;
  }

  private static List<Parameter> containerChildren(final int type, final byte[] value, final int depth,
                                                   final List<String> warnings) {
    final int start = switch (type) {
      case P_ROSPEC -> 6; // ROSpecID(4) + Priority(1) + CurrentState(1)
      case P_AISPEC -> value.length >= 2 ? 2 + 2 * u16(value, 0) : value.length;
      case P_INVENTORY_PARAMETER_SPEC -> 3; // InventoryParameterSpecID(2) + ProtocolID(1)
      case P_ANTENNA_CONFIGURATION -> 2; // AntennaID(2)
      case P_C1G2_INVENTORY_COMMAND -> 1; // TagInventoryStateAware/reserved
      case P_C1G2_FILTER -> 1; // T/reserved
      case P_RO_REPORT_SPEC -> 3; // ROReportTrigger(1) + N(2)
      default -> 0;
    };
    if (start >= value.length) {
      return List.of();
    }
    return parseMixed(value, start, value.length, depth + 1, warnings);
  }

  private static String summarizeTv(final int type, final byte[] value) {
    return switch (type) {
      case TV_EPC_96 -> "EPC = " + HEX.formatHex(value);
      case TV_ANTENNA_ID -> "Antena = " + u16(value, 0);
      case TV_PEAK_RSSI -> "RSSI = " + value[0] + " dBm";
      case TV_FIRST_SEEN_UTC -> "Primera vez (µs UTC) = " + u64(value);
      case TV_TAG_SEEN_COUNT -> "Veces visto = " + u16(value, 0);
      case TV_ROSPEC_ID -> "ROSpecID = " + u32(value, 0);
      default -> "";
    };
  }

  private static String summarizeTlv(final int type, final byte[] value) {
    return switch (type) {
      case P_LLRP_STATUS -> summarizeLlrpStatus(value);
      case P_EPC_DATA -> value.length >= 2 ? "Bits EPC = " + u16(value, 0) : "";
      case P_ROSPEC -> value.length >= 4 ? "ROSpecID = " + u32(value, 0) : "";
      case P_ANTENNA_CONFIGURATION -> value.length >= 2 ? "Antena = " + u16(value, 0) : "";
      case P_RF_TRANSMITTER -> summarizeRfTransmitter(value);
      case P_C1G2_TAG_INVENTORY_MASK -> summarizeInventoryMask(value);
      case P_C1G2_TAG_INVENTORY_STATE_UNAWARE_FILTER_ACTION -> value.length >= 1 ? "Action = " + (value[0] & 0xFF) : "";
      default -> "";
    };
  }

  private static String summarizeLlrpStatus(final byte[] value) {
    if (value.length < 4) {
      return "";
    }
    final int code = u16(value, 0);
    final int textLen = u16(value, 2);
    final String text = new String(value, 4, Math.clamp((long) value.length - 4, 0, textLen),
        java.nio.charset.StandardCharsets.UTF_8);
    return "LLRPStatus = " + code + (text.isEmpty() ? "" : " (" + text + ")");
  }

  private static String summarizeRfTransmitter(final byte[] value) {
    if (value.length < 6) {
      return "";
    }
    return "TransmitPower = " + u16(value, 4) + " · HopTable = " + u16(value, 0)
        + " · Channel = " + u16(value, 2);
  }

  private static String summarizeInventoryMask(final byte[] value) {
    if (value.length < 5) {
      return "";
    }
    return "MB = " + ((value[0] >> 6) & 0x3) + " · Pointer = " + u16(value, 1)
        + " · bits = " + u16(value, 3) + " · mask = " + HEX.formatHex(Arrays.copyOfRange(value, 5, value.length));
  }

  private static String messageName(final int type) {
    return MESSAGE_NAMES.getOrDefault(type, "DESCONOCIDO-" + type);
  }

  private static int u16(final byte[] data, final int offset) {
    return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
  }

  private static long u32(final byte[] data, final int offset) {
    return ((long) (data[offset] & 0xFF) << 24)
        | ((long) (data[offset + 1] & 0xFF) << 16)
        | ((long) (data[offset + 2] & 0xFF) << 8)
        | (data[offset + 3] & 0xFF);
  }

  private static long u64(final byte[] data) {
    return (u32(data, 0) << 32) | u32(data, 4);
  }
}
