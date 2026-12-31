package dev.jpje.rfidmqtt.llrp;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jspecify.annotations.NonNull;

/**
 * Builders and parsers for the LLRP messages used by the lab.
 */
public final class LlrpMessages {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();
  private static final Pattern HEX_PATTERN = Pattern.compile("[0-9A-F]+");

  private LlrpMessages() {
  }

  /**
   * ADD_ROSPEC with one ROSpec: start on START_ROSPEC (Null trigger), run until STOP_ROSPEC,
   * all antennas (id 0), EPC Gen2 inventory, report EPC + ROSpecID + antenna + RSSI + first seen + count.
   */
  public static byte[] addRoSpecBody(final long roSpecId) {
    return addRoSpecBody(roSpecId, "");
  }

  /**
   * Same ROSpec, optionally with a C1G2Filter that keeps only EPCs starting with {@code epcPrefix}.
   * The filter travels inside AISpec -> InventoryParameterSpec -> AntennaConfiguration ->
   * C1G2InventoryCommand -> C1G2Filter -> C1G2TagInventoryMask (EPC memory, pointer 0).
   */
  public static byte[] addRoSpecBody(final long roSpecId, final String epcPrefix) {
    final String prefix = normalizeEpcPrefix(epcPrefix);
    final byte[] startTrigger = tlv(P_ROSPEC_START_TRIGGER, new Bytes().u8(0).toBytes());          // 0 = Null
    final byte[] stopTrigger = tlv(P_ROSPEC_STOP_TRIGGER, new Bytes().u8(0).u32(0).toBytes());      // 0 = Null
    final byte[] boundary = tlv(P_RO_BOUNDARY_SPEC, startTrigger, stopTrigger);
    final byte[] aiStop = tlv(P_AISPEC_STOP_TRIGGER, new Bytes().u8(0).u32(0).toBytes());
    final byte[] inventory = inventoryParameterSpec(prefix);
    final byte[] aiSpec = tlv(P_AISPEC, new Bytes().u16(1).u16(0).toBytes(), aiStop, inventory);   // 1 antenna id: 0 = all
    // bits: ROSpecID(15) AntennaID(12) PeakRSSI(10) FirstSeenTimestamp(9) TagSeenCount(7)
    final int selector = 0x8000 | 0x1000 | 0x0400 | 0x0200 | 0x0080;
    final byte[] content = tlv(P_TAG_REPORT_CONTENT_SELECTOR, new Bytes().u16(selector).toBytes());
    final byte[] report = tlv(P_RO_REPORT_SPEC, new Bytes().u8(1).u16(0).toBytes(), content);       // 1 = upon N tags or end of AISpec
    return tlv(P_ROSPEC, new Bytes().u32(roSpecId).u8(0).u8(0).toBytes(), boundary, aiSpec, report);
  }

  /**
   * Normalizes an EPC filter prefix; empty means no filter.
   */
  public static String normalizeEpcPrefix(final String prefix) {
    if (prefix == null || prefix.isBlank()) {
      return "";
    }
    final String normalized = prefix.trim().toUpperCase(Locale.ROOT);
    if (!HEX_PATTERN.matcher(normalized).matches()) {
      throw new IllegalArgumentException("epcPrefix debe ser hexadecimal");
    }
    if (normalized.length() > 16_380) {
      throw new IllegalArgumentException("epcPrefix demasiado largo");
    }
    return normalized;
  }

  /**
   * SET_READER_CONFIG body: ResetToFactoryDefault=false + AntennaConfiguration with RFTransmitter power.
   */
  public static byte[] setReaderConfigBody(final int antennaId, final int powerDbm) {
    if (antennaId < 0 || antennaId > 0xFFFF) {
      throw new IllegalArgumentException("AntennaID debe estar entre 0 y 65535");
    }
    final int powerIndex = Math.clamp(powerDbm, 0, 33); // lab simplified TransmitPowerTable: index = dBm
    final byte[] transmitter = tlv(P_RF_TRANSMITTER,
      new Bytes().u16(0).u16(0).u16(powerIndex).toBytes());
    final byte[] antenna = tlv(P_ANTENNA_CONFIGURATION, new Bytes().u16(antennaId).raw(transmitter).toBytes());
    return new Bytes().u8(0).raw(antenna).toBytes(); // ResetToFactoryDefault bit = 0
  }

  /**
   * Parses SET_READER_CONFIG and extracts every AntennaConfiguration power.
   */
  public static ReaderConfig parseSetReaderConfig(final byte[] body) {
    if (body.length < 1) {
      throw new IllegalArgumentException("SET_READER_CONFIG sin ResetToFactoryDefault");
    }
    final boolean reset = (body[0] & 0x80) != 0;
    final List<AntennaConfig> antennas = new ArrayList<>();
    final ByteBuffer buffer = ByteBuffer.wrap(body, 1, body.length - 1);
    while (buffer.hasRemaining()) {
      final Tlv parameter = nextTlv(buffer, "SET_READER_CONFIG");
      if (parameter.type() == P_ANTENNA_CONFIGURATION) {
        antennas.add(parseAntennaConfig(parameter));
      }
    }
    return new ReaderConfig(reset, antennas);
  }

  /**
   * Extracts the ROSpecID from an ADD_ROSPEC body (ROSpec TLV header = 4 bytes).
   */
  public static long roSpecIdFromAdd(final byte[] body) {
    if (body.length < 4) {
      throw new IllegalArgumentException("ADD_ROSPEC without ROSpec parameter");
    }
    final int type = ByteBuffer.wrap(body).getShort() & 0x3FF;
    if (type != P_ROSPEC) {
      throw new IllegalArgumentException("ADD_ROSPEC without ROSpec parameter");
    }
    if (body.length < 10) {
      throw new IllegalArgumentException("ROSpec parameter too short");
    }
    return readU32(body, 4);
  }

  /**
   * Walks the ROSpec TLV tree and checks the fields the lab relies on. Throws
   * IllegalArgumentException with a human-readable reason when a frame is malformed, so the
   * emulated reader can answer M_FieldError instead of dying on bad input.
   */
  public static RoSpecInfo inspectAddRoSpec(final byte[] body) {
    final long id = roSpecIdFromAdd(body);
    final int declared = u16(body);
    if (declared != body.length) {
      throw new IllegalArgumentException("ROSpec TLV length " + declared + " != body length " + body.length);
    }
    if (body.length < 4 + 6) {
      throw new IllegalArgumentException("ROSpec parameter too short");
    }
    final int priority = body[8] & 0xFF;
    final int state = body[9] & 0xFF;
    final ByteBuffer buffer = ByteBuffer.wrap(body, 10, body.length - 10);
    BoundaryInfo boundary = null;
    AiSpecInfo aiSpec = null;
    ReportInfo report = null;
    while (buffer.hasRemaining()) {
      final Tlv parameter = nextTlv(buffer, "ROSpec");
      switch (parameter.type()) {
        case P_RO_BOUNDARY_SPEC -> boundary = parseBoundary(parameter);
        case P_AISPEC -> aiSpec = parseAiSpec(parameter);
        case P_RO_REPORT_SPEC -> report = parseReportSpec(parameter);
        default -> {
          // Other optional children are allowed; they are ignored by this lab subset.
        }
      }
    }
    if (boundary == null || aiSpec == null || report == null) {
      throw new IllegalArgumentException("ROSpec needs ROBoundarySpec, AISpec and ROReportSpec");
    }
    return new RoSpecInfo(id, priority, state, boundary.startTriggerType(), boundary.stopTriggerType(),
      aiSpec.antennaIds(), aiSpec.inventoryParameterSpecId(), aiSpec.protocolId(),
      report.reportTrigger(), report.reportN(), report.selector(), aiSpec.epcPrefix());
  }

  /**
   * GET_SUPPORTED_VERSION_RESPONSE: CurrentVersion u8 + SupportedVersion u8 + LLRPStatus TLV.
   */
  public static byte[] getSupportedVersionResponse(final int currentVersion, final int supportedVersion) {
    return new Bytes()
      .u8(currentVersion)
      .u8(supportedVersion)
      .raw(llrpStatus(M_SUCCESS, ""))
      .toBytes();
  }

  public static VersionInfo parseGetSupportedVersionResponse(final byte[] body) {
    if (body.length < 2) {
      throw new IllegalArgumentException("GET_SUPPORTED_VERSION_RESPONSE needs CurrentVersion and SupportedVersion");
    }
    return new VersionInfo(body[0] & 0xFF, body[1] & 0xFF);
  }

  /**
   * SET_PROTOCOL_VERSION body: the desired protocol version as one byte.
   */
  public static byte[] protocolVersionBody(final int version) {
    if (version < 0 || version > 0xFF) {
      throw new IllegalArgumentException("ProtocolVersion must fit in one byte");
    }
    return new Bytes().u8(version).toBytes();
  }

  public static int protocolVersion(final byte[] body) {
    if (body.length < 1) {
      throw new IllegalArgumentException("SET_PROTOCOL_VERSION without ProtocolVersion");
    }
    return body[0] & 0xFF;
  }

  public static byte[] readerEventConnectionSuccess() {
    final long micros = System.currentTimeMillis() * 1000;
    return tlv(P_READER_EVENT_NOTIFICATION_DATA,
      tlv(P_UTC_TIMESTAMP, new Bytes().u64(micros).toBytes()),
      tlv(P_CONNECTION_ATTEMPT_EVENT, new Bytes().u16(0).toBytes())); // 0 = Success
  }

  /**
   * True if a READER_EVENT_NOTIFICATION body has ConnectionAttemptEvent = Success.
   */
  public static boolean isConnectionSuccess(final byte[] body) {
    final ByteBuffer buffer = ByteBuffer.wrap(body);
    buffer.position(4); // inside ReaderEventNotificationData
    while (buffer.remaining() >= 4) {
      final int type = buffer.getShort() & 0x3FF;
      final int len = buffer.getShort() & 0xFFFF;
      if (type == P_CONNECTION_ATTEMPT_EVENT) {
        return (buffer.getShort() & 0xFFFF) == 0;
      }
      buffer.position(buffer.position() + len - 4);
    }
    return false;
  }

  public static byte[] roAccessReport(final long roSpecId, final List<TagRead> reads) {
    if (reads == null) {
      throw new IllegalArgumentException("read list cannot be null");
    }
    if (reads.isEmpty()) {
      return new byte[0];
    }
    final var body = new Bytes();
    for (final TagRead read : reads) {
      final String epcHex = read.epcHex();
      if (epcHex == null || epcHex.isBlank()) {
        throw new IllegalArgumentException("TagRead EPC hex cannot be null or empty");
      }
      if (!epcHex.matches("[0-9A-Fa-f]+")) {
        throw new IllegalArgumentException("EPC hex must contain only hex characters");
      }
      body.raw(tlv(P_TAG_REPORT_DATA,
        tv(TV_EPC_96, HEX.parseHex(epcHex)),
        tv(TV_ROSPEC_ID, new Bytes().u32(roSpecId).toBytes()),
        tv(TV_ANTENNA_ID, new Bytes().u16(read.antennaId()).toBytes()),
        tv(TV_PEAK_RSSI, new Bytes().u8(read.peakRssi()).toBytes()),
        tv(TV_FIRST_SEEN_UTC, new Bytes().u64(read.firstSeenUtcMicros()).toBytes()),
        tv(TV_TAG_SEEN_COUNT, new Bytes().u16(read.seenCount()).toBytes())));
    }
    return body.toBytes();
  }

  /**
   * Parses every TagReportData in an RO_ACCESS_REPORT. Accepts EPC-96 (TV) and EPCData (TLV).
   */
  public static List<TagRead> parseRoAccessReport(final byte[] body) {
    final List<TagRead> out = new ArrayList<>();
    final ByteBuffer buffer = ByteBuffer.wrap(body);
    while (buffer.remaining() >= 4) {
      final int type = buffer.getShort() & 0x3FF;
      final int len = buffer.getShort() & 0xFFFF;
      final int end = buffer.position() + len - 4;
      if (type == P_TAG_REPORT_DATA) {
        out.add(parseTagReportData(buffer, end));
      }
      buffer.position(end);
    }
    return out;
  }

  private static byte[] inventoryParameterSpec(final String prefix) {
    if (prefix.isEmpty()) {
      return tlv(P_INVENTORY_PARAMETER_SPEC, new Bytes().u16(1).u8(1).toBytes()); // 1 = EPC C1G2
    }
    final byte[] maskValue = new Bytes().u8(0x40).u16(0).u16(prefix.length() * 4)
      .raw(HEX.parseHex(prefix.length() % 2 == 0 ? prefix : prefix + "0")).toBytes(); // MB=1 EPC, Pointer=0
    final byte[] mask = tlv(P_C1G2_TAG_INVENTORY_MASK, maskValue);
    final byte[] action = tlv(P_C1G2_TAG_INVENTORY_STATE_UNAWARE_FILTER_ACTION, new Bytes().u8(0).toBytes());
    final byte[] filter = tlv(P_C1G2_FILTER, new Bytes().u8(0).toBytes(), mask, action); // T=0 unspecified
    final byte[] command = tlv(P_C1G2_INVENTORY_COMMAND, new Bytes().u8(0).toBytes(), filter); // state unaware
    final byte[] antenna = tlv(P_ANTENNA_CONFIGURATION, new Bytes().u16(0).raw(command).toBytes());
    return tlv(P_INVENTORY_PARAMETER_SPEC, new Bytes().u16(1).u8(1).raw(antenna).toBytes());
  }

  private static AntennaConfig parseAntennaConfig(final Tlv parameter) {
    final byte[] value = requireLength(parameter, 2);
    final int antennaId = ((value[0] & 0xFF) << 8) | (value[1] & 0xFF);
    Integer powerDbm = null;
    final ByteBuffer inner = ByteBuffer.wrap(value, 2, value.length - 2);
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "AntennaConfiguration");
      if (child.type() == P_RF_TRANSMITTER) {
        final byte[] transmitter = requireLength(child, 6);
        powerDbm = ((transmitter[4] & 0xFF) << 8) | (transmitter[5] & 0xFF);
      }
    }
    return new AntennaConfig(antennaId, powerDbm);
  }

  private static BoundaryInfo parseBoundary(final Tlv parameter) {
    int startTrigger = -1;
    int stopTrigger = -1;
    final ByteBuffer inner = ByteBuffer.wrap(parameter.value());
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "ROBoundarySpec");
      if (child.type() == P_ROSPEC_START_TRIGGER) {
        startTrigger = requireLength(child, 1)[0] & 0xFF;
      } else if (child.type() == P_ROSPEC_STOP_TRIGGER) {
        stopTrigger = requireLength(child, 5)[0] & 0xFF;
      }
    }
    if (startTrigger < 0 || stopTrigger < 0) {
      throw new IllegalArgumentException("ROBoundarySpec needs ROSpecStartTrigger and ROSpecStopTrigger");
    }
    return new BoundaryInfo(startTrigger, stopTrigger);
  }

  private static AiSpecInfo parseAiSpec(final Tlv parameter) {
    final ByteBuffer inner = ByteBuffer.wrap(parameter.value());
    if (inner.remaining() < 2) {
      throw new IllegalArgumentException("AISpec missing AntennaCount");
    }
    final int count = inner.getShort() & 0xFFFF;
    if (count < 1 || inner.remaining() < 2 * count) {
      throw new IllegalArgumentException("AISpec AntennaIDs count " + count + " does not fit");
    }
    final List<Integer> antennaIds = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      antennaIds.add(inner.getShort() & 0xFFFF);
    }
    boolean sawStop = false;
    int inventoryId = -1;
    int protocol = -1;
    String epcPrefix = "";
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "AISpec");
      if (child.type() == P_AISPEC_STOP_TRIGGER) {
        requireLength(child, 5);
        sawStop = true;
      } else if (child.type() == P_INVENTORY_PARAMETER_SPEC) {
        final byte[] value = requireLength(child, 3);
        inventoryId = ((value[0] & 0xFF) << 8) | (value[1] & 0xFF);
        protocol = value[2] & 0xFF;
        epcPrefix = parseInventoryFilter(child);
      }
    }
    if (!sawStop || inventoryId < 0) {
      throw new IllegalArgumentException("AISpec needs AISpecStopTrigger and InventoryParameterSpec");
    }
    return new AiSpecInfo(List.copyOf(antennaIds), inventoryId, protocol, epcPrefix);
  }

  private static String parseInventoryFilter(final Tlv parameter) {
    final byte[] value = parameter.value();
    final ByteBuffer inner = ByteBuffer.wrap(value, 3, value.length - 3);
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "InventoryParameterSpec");
      if (child.type() == P_ANTENNA_CONFIGURATION) {
        final String prefix = parseAntennaFilter(child);
        if (!prefix.isEmpty()) {
          return prefix;
        }
      }
    }
    return "";
  }

  private static String parseAntennaFilter(final Tlv parameter) {
    final byte[] value = requireLength(parameter, 2);
    final ByteBuffer inner = ByteBuffer.wrap(value, 2, value.length - 2);
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "AntennaConfiguration");
      if (child.type() == P_C1G2_INVENTORY_COMMAND) {
        final String prefix = parseInventoryCommandFilter(child);
        if (!prefix.isEmpty()) {
          return prefix;
        }
      }
    }
    return "";
  }

  private static String parseInventoryCommandFilter(final Tlv parameter) {
    final byte[] value = requireLength(parameter, 1);
    final ByteBuffer inner = ByteBuffer.wrap(value, 1, value.length - 1);
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "C1G2InventoryCommand");
      if (child.type() == P_C1G2_FILTER) {
        final String prefix = parseC1G2Filter(child);
        if (!prefix.isEmpty()) {
          return prefix;
        }
      }
    }
    return "";
  }

  private static String parseC1G2Filter(final Tlv parameter) {
    final byte[] value = requireLength(parameter, 1);
    final ByteBuffer inner = ByteBuffer.wrap(value, 1, value.length - 1);
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "C1G2Filter");
      if (child.type() == P_C1G2_TAG_INVENTORY_MASK) {
        return parseTagInventoryMask(child);
      }
    }
    return "";
  }

  private static String parseTagInventoryMask(final Tlv parameter) {
    final byte[] value = requireLength(parameter, 5);
    final int mb = (value[0] >> 6) & 0x3;
    final int pointer = ((value[1] & 0xFF) << 8) | (value[2] & 0xFF);
    final int bitCount = ((value[3] & 0xFF) << 8) | (value[4] & 0xFF);
    if (mb != 1) {
      throw new IllegalArgumentException("Solo se soporta filtro sobre memoria EPC (MB=1)");
    }
    if (pointer != 0) {
      throw new IllegalArgumentException("Solo se soporta filtro desde el primer bit (Pointer=0)");
    }
    if (bitCount % 4 != 0) {
      throw new IllegalArgumentException("El filtro EPC debe estar alineado a nibbles");
    }
    final int maskBytes = (bitCount + 7) / 8;
    if (maskBytes > value.length - 5) {
      throw new IllegalArgumentException("C1G2TagInventoryMask truncada");
    }
    final byte[] mask = Arrays.copyOfRange(value, 5, 5 + maskBytes);
    return HEX.formatHex(mask).substring(0, bitCount / 4);
  }

  private static ReportInfo parseReportSpec(final Tlv parameter) {
    final byte[] value = requireLength(parameter, 3);
    final int reportTrigger = value[0] & 0xFF;
    final int reportN = ((value[1] & 0xFF) << 8) | (value[2] & 0xFF);
    int selector = -1;
    final ByteBuffer inner = ByteBuffer.wrap(parameter.value(), 3, parameter.value().length - 3);
    while (inner.hasRemaining()) {
      final Tlv child = nextTlv(inner, "ROReportSpec");
      if (child.type() == P_TAG_REPORT_CONTENT_SELECTOR) {
        final byte[] selectorBytes = requireLength(child, 2);
        selector = ((selectorBytes[0] & 0xFF) << 8) | (selectorBytes[1] & 0xFF);
      }
    }
    if (selector < 0) {
      throw new IllegalArgumentException("ROReportSpec missing TagReportContentSelector");
    }
    return new ReportInfo(reportTrigger, reportN, selector);
  }

  private static Tlv nextTlv(final ByteBuffer buffer, final String owner) {
    if (buffer.remaining() < 4) {
      throw new IllegalArgumentException(owner + " has a truncated TLV header");
    }
    final int rawType = buffer.getShort() & 0x3FF;
    final int len = buffer.getShort() & 0xFFFF;
    if (len < 4 || len - 4 > buffer.remaining()) {
      throw new IllegalArgumentException(owner + " TLV " + rawType + " has invalid length " + len);
    }
    final byte[] value = new byte[len - 4];
    buffer.get(value);
    return new Tlv(rawType, value);
  }

  private static byte[] requireLength(final Tlv tlv, final int min) {
    if (tlv.value().length < min) {
      throw new IllegalArgumentException("Parameter " + tlv.type() + " needs at least " + min + " value bytes");
    }
    return tlv.value();
  }

  private static int u16(final byte[] data) {
    return ((data[2] & 0xFF) << 8) | (data[2 + 1] & 0xFF);
  }

  private static TagRead parseTagReportData(final ByteBuffer buffer, final int end) {
    String epc = null;
    int antenna = 0;
    int rssi = 0;
    long firstSeen = 0;
    int count = 1;
    while (buffer.position() < end) {
      final int headerByte = buffer.get(buffer.position()) & 0xFF;
      if ((headerByte & 0x80) != 0) { // TV
        buffer.get();
        final int tvType = headerByte & 0x7F;
        if (tvType >= TV_LEN.length) {
          throw new IllegalArgumentException("Unknown TV parameter " + tvType);
        }
        final byte[] value = new byte[TV_LEN[tvType]];
        buffer.get(value);
        final ByteBuffer vb = ByteBuffer.wrap(value);
        switch (tvType) {
          case TV_EPC_96 -> epc = HEX.formatHex(value);
          case TV_ANTENNA_ID -> antenna = vb.getShort() & 0xFFFF;
          case TV_PEAK_RSSI -> rssi = vb.get();
          case TV_FIRST_SEEN_UTC -> firstSeen = vb.getLong();
          case TV_TAG_SEEN_COUNT -> count = vb.getShort() & 0xFFFF;
          default -> { /* ignored field */ }
        }
      } else { // TLV
        final int type = buffer.getShort() & 0x3FF;
        final int len = buffer.getShort() & 0xFFFF;
        final int pEnd = buffer.position() + len - 4;
        if (type == P_EPC_DATA) {
          final int bits = buffer.getShort() & 0xFFFF;
          final byte[] value = new byte[(bits + 7) / 8];
          buffer.get(value);
          epc = HEX.formatHex(value);
        }
        buffer.position(pEnd);
      }
    }
    if (epc == null) {
      throw new IllegalArgumentException("TagReportData without EPC");
    }
    return new TagRead(epc, antenna, rssi, firstSeen, count);
  }

  public record AntennaConfig(int antennaId, Integer powerDbm) {
  }

  public record ReaderConfig(boolean resetToFactoryDefaults, List<AntennaConfig> antennas) {
    public ReaderConfig {
      antennas = antennas == null ? List.of() : List.copyOf(antennas);
    }
  }

  /**
   * Validated summary of the ROSpec carried by an ADD_ROSPEC body.
   */
  public record RoSpecInfo(long roSpecId, int priority, int currentState,
                           int startTriggerType, int stopTriggerType,
                           List<Integer> antennaIds, int inventoryParameterSpecId, int protocolId,
                           int reportTrigger, int reportN, int selector, String epcPrefix) {

    public RoSpecInfo {
      antennaIds = antennaIds == null ? List.of() : List.copyOf(antennaIds);
    }
  }

  /**
   * Version fields carried by GET_SUPPORTED_VERSION_RESPONSE.
   */
  public record VersionInfo(int currentVersion, int supportedVersion) {
  }

  private record BoundaryInfo(int startTriggerType, int stopTriggerType) {
  }

  private record AiSpecInfo(List<Integer> antennaIds, int inventoryParameterSpecId, int protocolId,
                            String epcPrefix) {
  }

  private record ReportInfo(int reportTrigger, int reportN, int selector) {
  }

  private record Tlv(int type, byte[] value) {
    @Override
    public boolean equals(final Object other) {
      return other instanceof Tlv(final int otherType, final byte[] otherValue)
        && type == otherType && Arrays.equals(value, otherValue);
    }

    @Override
    public int hashCode() {
      return 31 * Integer.hashCode(type) + Arrays.hashCode(value);
    }

    @Override
    public @NonNull String toString() {
      return "Tlv[type=" + type + ", value=" + Arrays.toString(value) + "]";
    }
  }
}
