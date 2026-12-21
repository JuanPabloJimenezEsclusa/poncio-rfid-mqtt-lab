package dev.jpje.rfidmqtt.education;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decodes an LLRP frame into its header fields and TLV/TV parameter tree so a human
 * can compare the bytes on the wire with the tables of the LLRP 1.0.1 specification.
 */
public class LlrpEducationService {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();

  private static final Map<Integer, String> MESSAGE_NAMES = Map.ofEntries(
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
      Map.entry(P_RO_REPORT_SPEC, "ROReportSpec"),
      Map.entry(P_TAG_REPORT_CONTENT_SELECTOR, "TagReportContentSelector"),
      Map.entry(P_TAG_REPORT_DATA, "TagReportData"),
      Map.entry(P_EPC_DATA, "EPCData"),
      Map.entry(P_READER_EVENT_NOTIFICATION_DATA, "ReaderEventNotificationData"),
      Map.entry(P_CONNECTION_ATTEMPT_EVENT, "ConnectionAttemptEvent"),
      Map.entry(P_LLRP_STATUS, "LLRPStatus"));

  private static final Set<Integer> CONTAINERS = Set.of(
      P_ROSPEC, P_RO_BOUNDARY_SPEC, P_AISPEC, P_RO_REPORT_SPEC,
      P_TAG_REPORT_DATA, P_READER_EVENT_NOTIFICATION_DATA);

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
  }

  public LlrpExplanation explain(String rawHex) {
    if (rawHex == null) {
      throw new IllegalArgumentException("Indica una trama LLRP hexadecimal");
    }
    String clean = rawHex.replaceAll("[\\s:]", "");
    if (!clean.matches("([0-9A-Fa-f]{2})+")) {
      throw new IllegalArgumentException("La trama LLRP debe ser hexadecimal y tener un número par de dígitos");
    }
    if (clean.length() < HEADER_LEN * 2) {
      throw new IllegalArgumentException("La cabecera LLRP ocupa 10 bytes (20 dígitos hexadecimales)");
    }
    byte[] raw = HEX.parseHex(clean);
    int first = ((raw[0] & 0xFF) << 8) | (raw[1] & 0xFF);
    int version = (first >> 10) & 0x7;
    int type = first & 0x3FF;
    long declared = u32(raw, 2);
    int id = (int) u32(raw, 6);
    int actual = raw.length;
    List<String> warnings = new ArrayList<>();
    boolean versionValid = version == VERSION;
    boolean lengthValid = declared == actual && declared >= HEADER_LEN && declared <= MAX_MESSAGE_LEN;
    if (!versionValid) {
      warnings.add("Versión LLRP " + version + "; este laboratorio implementa la versión " + VERSION);
    }
    if (!lengthValid) {
      warnings.add("La longitud declarada (" + declared + ") no coincide con los bytes recibidos (" + actual + ")");
    }

    String headerBits = "%80s".formatted(Long.toBinaryString((long) first << 64 | (u32(raw, 2) << 32) | u32(raw, 6)))
        .replace(' ', '0');
    List<HeaderField> header = List.of(
        new HeaderField("Reservado", 0, 3, headerBits.substring(0, 3),
            String.valueOf(Integer.parseInt(headerBits.substring(0, 3), 2)), "Debe viajar a cero"),
        new HeaderField("Versión", 3, 6, headerBits.substring(3, 6), String.valueOf(version),
            "Versión del protocolo; 1 = LLRP 1.0.1"),
        new HeaderField("Tipo", 6, 16, headerBits.substring(6, 16), String.valueOf(type),
            messageName(type)),
        new HeaderField("Longitud", 16, 48, headerBits.substring(16, 48), String.valueOf(declared),
            "Bytes totales, cabecera incluida"),
        new HeaderField("Message ID", 48, 80, headerBits.substring(48, 80), String.valueOf(id),
            "Casa cada petición con su respuesta"));
    byte[] body = actual > HEADER_LEN ? Arrays.copyOfRange(raw, HEADER_LEN, actual) : new byte[0];
    List<Parameter> parameters = explainBody(type, body, warnings);
    return new LlrpExplanation(rawHex, HEX.formatHex(raw), version, type, messageName(type), id,
        (int) Math.min(declared, Integer.MAX_VALUE), actual, lengthValid, versionValid, header,
        HEX.formatHex(body), parameters, warnings);
  }

  private static List<Parameter> explainBody(int messageType, byte[] body, List<String> warnings) {
    if (body.length == 0) {
      return List.of();
    }
    if (ROSPEC_ID_MESSAGES.contains(messageType)) {
      if (body.length < 4) {
        warnings.add("El cuerpo de este mensaje debería contener un ROSpecID de 4 bytes");
        return List.of();
      }
      long roSpecId = u32(body, 0);
      return List.of(new Parameter("U32", 0, "ROSpecID", 0, 4, HEX.formatHex(Arrays.copyOf(body, 4)),
          String.valueOf(roSpecId), List.of()));
    }
    return parseMixed(body, 0, body.length, 0, warnings);
  }

  private static List<Parameter> parseMixed(byte[] data, int from, int to, int depth, List<String> warnings) {
    List<Parameter> out = new ArrayList<>();
    int p = from;
    while (p < to) {
      int first = data[p] & 0xFF;
      if ((first & 0x80) != 0) {
        p = parseTv(data, p, to, out, warnings);
      } else {
        p = parseTlv(data, p, to, depth, out, warnings);
      }
      if (p < 0) {
        break;
      }
    }
    return out;
  }

  private static int parseTv(byte[] data, int p, int to, List<Parameter> out, List<String> warnings) {
    int tvType = data[p] & 0x7F;
    Integer valueLen = TV_LENGTHS.get(tvType);
    if (valueLen == null || p + 1 + valueLen > to) {
      warnings.add("Parámetro TV desconocido o truncado en el offset " + p);
      return -1;
    }
    byte[] value = Arrays.copyOfRange(data, p + 1, p + 1 + valueLen);
    out.add(new Parameter("TV", tvType, TV_NAMES.getOrDefault(tvType, "TV-" + tvType), p, 1 + valueLen,
        HEX.formatHex(value), summarizeTv(tvType, value), List.of()));
    return p + 1 + valueLen;
  }

  private static int parseTlv(byte[] data, int p, int to, int depth, List<Parameter> out,
                              List<String> warnings) {
    if (p + 4 > to) {
      warnings.add("Cabecera TLV truncada en el offset " + p);
      return -1;
    }
    int type = u16(data, p) & 0x3FF;
    int len = u16(data, p + 2);
    if (len < 4 || p + len > to) {
      warnings.add("Parámetro TLV con longitud inválida en el offset " + p);
      return -1;
    }
    byte[] value = Arrays.copyOfRange(data, p + 4, p + len);
    List<Parameter> children = List.of();
    if (CONTAINERS.contains(type) && depth < 6) {
      children = containerChildren(type, value, depth, warnings);
    }
    out.add(new Parameter("TLV", type, PARAM_NAMES.getOrDefault(type, "TLV-" + type), p, len,
        HEX.formatHex(value), summarizeTlv(type, value), children));
    return p + len;
  }

  private static List<Parameter> containerChildren(int type, byte[] value, int depth,
                                                   List<String> warnings) {
    int start = switch (type) {
      case P_ROSPEC -> 6; // ROSpecID(4) + Priority(1) + CurrentState(1)
      case P_AISPEC -> value.length >= 2 ? 2 + 2 * u16(value, 0) : value.length;
      case P_RO_REPORT_SPEC -> 3; // ROReportTrigger(1) + N(2)
      default -> 0;
    };
    if (start >= value.length) {
      return List.of();
    }
    return parseMixed(value, start, value.length, depth + 1, warnings);
  }

  private static String summarizeTv(int type, byte[] value) {
    return switch (type) {
      case TV_EPC_96 -> "EPC = " + HEX.formatHex(value);
      case TV_ANTENNA_ID -> "Antena = " + u16(value, 0);
      case TV_PEAK_RSSI -> "RSSI = " + (byte) value[0] + " dBm";
      case TV_FIRST_SEEN_UTC -> "Primera vez (µs UTC) = " + u64(value, 0);
      case TV_TAG_SEEN_COUNT -> "Veces visto = " + u16(value, 0);
      case TV_ROSPEC_ID -> "ROSpecID = " + u32(value, 0);
      default -> "";
    };
  }

  private static String summarizeTlv(int type, byte[] value) {
    if (type == P_LLRP_STATUS && value.length >= 4) {
      int code = u16(value, 0);
      int textLen = u16(value, 2);
      String text = new String(value, 4, Math.clamp(value.length - 4, 0, textLen),
          java.nio.charset.StandardCharsets.UTF_8);
      return "LLRPStatus = " + code + (text.isEmpty() ? "" : " (" + text + ")");
    }
    if (type == P_EPC_DATA && value.length >= 2) {
      return "Bits EPC = " + u16(value, 0);
    }
    if (type == P_ROSPEC && value.length >= 4) {
      return "ROSpecID = " + u32(value, 0);
    }
    return "";
  }

  private static String messageName(int type) {
    return MESSAGE_NAMES.getOrDefault(type, "DESCONOCIDO-" + type);
  }

  private static int u16(byte[] data, int offset) {
    return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
  }

  private static long u32(byte[] data, int offset) {
    return ((long) (data[offset] & 0xFF) << 24)
        | ((long) (data[offset + 1] & 0xFF) << 16)
        | ((long) (data[offset + 2] & 0xFF) << 8)
        | (data[offset + 3] & 0xFF);
  }

  private static long u64(byte[] data, int offset) {
    return (u32(data, offset) << 32) | u32(data, offset + 4);
  }
}
