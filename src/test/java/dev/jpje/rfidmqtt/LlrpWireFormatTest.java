package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.IntStream;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

class LlrpWireFormatTest {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();
  private static final int ROSPEC_ID = 7;
  private static final int ROSPEC_ID_OFFSET = 4;
  private static final String EPC_HEX = "3074257BF7194E4000001A85";
  private static final int TAG_ANTENNA = 3;
  private static final int TAG_RSSI = -52;
  private static final long FIRST_SEEN_UTC_MICROS = 1_700_000_000_000_000L;
  private static final int TAG_SEEN_COUNT = 4;
  private static final int GET_SUPPORTED_ID = 7;
  private static final int SET_PROTOCOL_ID = 8;

  private static DataInputStream input(final int... values) {
    final byte[] bytes = new byte[values.length];
    IntStream.range(0, values.length).forEach(index -> bytes[index] = (byte) values[index]);
    return input(bytes);
  }

  private static DataInputStream input(final byte[] bytes) {
    return new DataInputStream(new ByteArrayInputStream(bytes));
  }

  @Test
  void messageCopiesPayloadOnEntryAndExit() {
    final byte[] raw = {1, 2};
    final var message = new Llrp.Message(Llrp.KEEPALIVE, 1, raw);
    raw[0] = 9;
    final byte[] returned = message.body();
    returned[1] = 9;

    assertThat(message.body()).as("payload cloned on entry and exit").containsExactly(1, 2);
  }

  @Test
  void headerAndStartRoSpecOnTheWire() {
    // 3 reservados + 3 version(3 = LLRP 2.0) + 10 tipo(22) | long 14 | id 42 | ROSpecID 1
    assertThat(HEX.formatHex(Llrp.encode(new Llrp.Message(Llrp.START_ROSPEC, 42, Llrp.roSpecIdBody(1)))))
      .as("START_ROSPEC frame bytes")
      .isEqualTo("0C160000000E0000002A00000001");
  }

  @Test
  void encodesVersionNegotiationMessages() {
    final var getSupported = new Llrp.Message(
      Llrp.NEGOTIATION_VERSION, Llrp.GET_SUPPORTED_VERSION, GET_SUPPORTED_ID, new byte[0]);
    final var setProtocol = new Llrp.Message(
      Llrp.NEGOTIATION_VERSION, Llrp.SET_PROTOCOL_VERSION, SET_PROTOCOL_ID,
      LlrpMessages.protocolVersionBody(3));

    assertThat(HEX.formatHex(Llrp.encode(getSupported))).as("GET_SUPPORTED_VERSION bytes")
      .isEqualTo("082E0000000A00000007");
    assertThat(HEX.formatHex(Llrp.encode(setProtocol))).as("SET_PROTOCOL_VERSION bytes")
      .isEqualTo("082F0000000B0000000803");
    assertThat(LlrpMessages.protocolVersion(LlrpMessages.protocolVersionBody(3))).as("protocol version")
      .isEqualTo(3);
  }

  @Test
  void encodesAndParsesSupportedVersionResponse() {
    final byte[] response = LlrpMessages.getSupportedVersionResponse(1, 3);

    assertThat(LlrpMessages.parseGetSupportedVersionResponse(response)).as("parsed version info")
      .isEqualTo(new LlrpMessages.VersionInfo(1, 3));
    assertThat(HEX.formatHex(response)).as("GET_SUPPORTED_VERSION_RESPONSE bytes")
      .isEqualTo("0103011F000800000000");
    assertThat(Llrp.statusCode(response, 2)).as("response status").isEqualTo(Llrp.M_SUCCESS);
  }

  @Test
  void validatesVersionsByMessageType() {
    assertThat(Llrp.isSupportedVersion(Llrp.VERSION)).as("LLRP 2.0 supported").isTrue();
    assertThat(Llrp.isSupportedVersion(4)).as("unknown version unsupported").isFalse();
    assertThat(Llrp.isValidVersionForMessage(Llrp.NEGOTIATION_VERSION, Llrp.GET_SUPPORTED_VERSION))
      .as("negotiation version for GET_SUPPORTED_VERSION").isTrue();
    assertThat(Llrp.isValidVersionForMessage(Llrp.NEGOTIATION_VERSION, Llrp.START_ROSPEC))
      .as("negotiation version rejected for START_ROSPEC").isFalse();
    assertThat(Llrp.isValidVersionForMessage(Llrp.INITIAL_VERSION, Llrp.START_ROSPEC))
      .as("initial version accepted for normal message").isTrue();
  }

  @Test
  void tagReportOnTheWire() {
    final var read = new TagRead(EPC_HEX, TAG_ANTENNA, TAG_RSSI, FIRST_SEEN_UTC_MICROS, TAG_SEEN_COUNT);
    final String wire = HEX.formatHex(LlrpMessages.roAccessReport(1, List.of(read)));

    // TagReportData (240, len 39) + TV: EPC-96(13) ROSpecID(9) AntennaID(1) PeakRSSI(6) FirstSeenUTC(2) TagSeenCount(8)
    assertThat(wire).as("RO_ACCESS_REPORT body bytes").isEqualTo(
      "00F00027"                 // TLV cabecera: tipo 240, longitud 39
        + "8D3074257BF7194E4000001A85"  // EPC-96: 12 bytes
        + "8900000001"                  // ROSpecID = 1
        + "810003"                      // AntennaID = 3
        + "86CC"                        // PeakRSSI = -52 (0xCC)
        + "8200060A24181E4000"          // FirstSeenUTC = 1700000000000000 µs
        + "880004");                    // TagSeenCount = 4
  }

  @Test
  void ourReportParsesBackToTheSameTag() {
    final var read = new TagRead(EPC_HEX, TAG_ANTENNA, TAG_RSSI, FIRST_SEEN_UTC_MICROS, TAG_SEEN_COUNT);

    assertThat(LlrpMessages.parseRoAccessReport(LlrpMessages.roAccessReport(1, List.of(read))))
      .as("parsed RO_ACCESS_REPORT").containsExactly(read);
  }

  @Test
  void addRoSpecCarriesTheParameterTree() {
    final byte[] body = LlrpMessages.addRoSpecBody(ROSPEC_ID);

    assertThat(LlrpMessages.roSpecIdFromAdd(body)).as("ROSpecID from ADD_ROSPEC").isEqualTo(ROSPEC_ID);
    // ROSpec(177) contiene ROBoundarySpec(178), AISpec(183) y ROReportSpec(237)
    final String wire = HEX.formatHex(body);
    assertThat(wire).as("ADD_ROSPEC body bytes")
      .startsWith("00B1") // 177
      .contains("00B2").contains("00B7").contains("00ED");
    assertThat(Llrp.readU32(body, ROSPEC_ID_OFFSET)).as("ROSpecID after TLV header").isEqualTo(ROSPEC_ID);
  }

  @Test
  void inspectsValidRoSpecTree() {
    final var info = LlrpMessages.inspectAddRoSpec(LlrpMessages.addRoSpecBody(ROSPEC_ID));

    assertThat(info).as("inspected ROSpec info")
      .isEqualTo(new LlrpMessages.RoSpecInfo(7, 0, 0, 0, 0, List.of(0), 1, 1, 1, 0, 0x9680, ""));
  }

  @Test
  void rejectsMalformedRoSpec() {
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(new byte[4]))
      .as("truncated ROSpec").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ROSpec");
    final byte[] wrongType = Llrp.tlv(Llrp.P_AISPEC, new Llrp.Bytes().u16(1).u16(0).toBytes());
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(wrongType))
      .as("wrong top-level TLV").isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("without ROSpec");
    final byte[] truncated = java.util.Arrays.copyOf(LlrpMessages.addRoSpecBody(ROSPEC_ID), 20);
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(truncated))
      .as("truncated ROSpec body").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("length");
    final byte[] missingChildren = Llrp.tlv(Llrp.P_ROSPEC,
      new Llrp.Bytes().u32(1).u8(0).u8(0).toBytes());
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(missingChildren))
      .as("ROSpec without required children").isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("ROBoundarySpec");
  }

  @Test
  void encodesReaderConfig() {
    final byte[] config = LlrpMessages.setReaderConfigBody(1, 12);

    assertThat(HEX.formatHex(config)).as("SET_READER_CONFIG bytes")
      .isEqualTo("0000DE0010000100E0000A00000000000C");
    assertThat(LlrpMessages.parseSetReaderConfig(config)).as("parsed SET_READER_CONFIG")
      .isEqualTo(new LlrpMessages.ReaderConfig(false,
        List.of(new LlrpMessages.AntennaConfig(1, 12))));
  }

  @Test
  void encodesFilteredRoSpec() {
    final byte[] filtered = LlrpMessages.addRoSpecBody(ROSPEC_ID, "e280");

    assertThat(HEX.formatHex(filtered)).as("filtered ADD_ROSPEC bytes").isEqualTo(
      "00B1006100000007000000B2001200B300050000B60009000000000000B700380001000000B80009000000000000BA002700010100DE00200000014A001A00014B001500014C000B4000000010E280014E00050000ED000D01000000EE00069680");
    final var info = LlrpMessages.inspectAddRoSpec(filtered);
    assertThat(info.epcPrefix()).as("filter prefix").isEqualTo("E280");
    assertThat(info.roSpecId()).as("filtered ROSpecID").isEqualTo(ROSPEC_ID);
    assertThat(LlrpMessages.addRoSpecBody(ROSPEC_ID, "")).as("empty filter equals unfiltered")
      .isEqualTo(LlrpMessages.addRoSpecBody(ROSPEC_ID));
  }

  @Test
  void rejectsInvalidReaderConfigAndFilter() {
    assertThatThrownBy(() -> LlrpMessages.addRoSpecBody(ROSPEC_ID, "XYZ"))
      .as("non-hex filter").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("hexadecimal");
    assertThatThrownBy(() -> LlrpMessages.parseSetReaderConfig(new byte[0]))
      .as("empty SET_READER_CONFIG").isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("ResetToFactoryDefault");
    assertThatThrownBy(() -> LlrpMessages.setReaderConfigBody(-1, 12))
      .as("negative antenna id").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("AntennaID");
  }

  @Test
  void messagesCompareByIdentityAndContent() {
    final byte[] body = Llrp.roSpecIdBody(1);
    final var message = new Llrp.Message(Llrp.START_ROSPEC, 7, body);
    final var same = new Llrp.Message(Llrp.START_ROSPEC, 7, Llrp.roSpecIdBody(1));

    assertThat(message).as("message equality and hash")
      .isEqualTo(same)
      .hasSameHashCodeAs(same)
      .isNotEqualTo(new Llrp.Message(Llrp.STOP_ROSPEC, 7, body))
      .isNotEqualTo(new Llrp.Message(Llrp.START_ROSPEC, 8, body))
      .isNotEqualTo(new Llrp.Message(Llrp.NEGOTIATION_VERSION, Llrp.START_ROSPEC, 7, body))
      .isNotEqualTo(new Llrp.Message(Llrp.START_ROSPEC, 7, new byte[]{1}));
    assertThat(message.toString()).as("message toString").contains("type=" + Llrp.START_ROSPEC, "id=7");
  }

  @Test
  void rejectsBadVersionAndLength() {
    assertThatThrownBy(() -> Llrp.read(input(0, 0)))
      .as("version 0").isInstanceOf(IOException.class).hasMessageContaining("version");
    assertThatThrownBy(() -> Llrp.read(input(0x10, 0x16, 0x00, 0x00, 0x00, 0x0A)))
      .as("unsupported version 4").isInstanceOf(IOException.class).hasMessageContaining("version");
    assertThatThrownBy(() -> Llrp.read(input(0x0C, 0x16, 0x00, 0x00, 0x00, 0x05)))
      .as("length below header").isInstanceOf(IOException.class).hasMessageContaining("length");
    assertThatThrownBy(() -> Llrp.read(input(0x0C, 0x16, 0x00, 0x10, 0x00, 0x01)))
      .as("message length above guard").isInstanceOf(IOException.class).hasMessageContaining("length");
    final var unsupportedMessage = new Llrp.Message(4, Llrp.KEEPALIVE, 9, new byte[0]);
    assertThatThrownBy(() -> Llrp.encode(unsupportedMessage))
      .as("encode unsupported version").isInstanceOf(IllegalArgumentException.class);
    final var versionZero = new Llrp.Message(0, Llrp.KEEPALIVE, 9, new byte[0]);
    assertThatThrownBy(() -> Llrp.encode(versionZero))
      .as("encode version zero rejected").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void acceptsVersionOneAndVersionThreeMessages() throws IOException {
    final var initialMessage = new Llrp.Message(Llrp.INITIAL_VERSION, Llrp.KEEPALIVE, 9, new byte[]{1, 2});
    assertThat(Llrp.read(input(Llrp.encode(initialMessage)))).as("initial version round trip")
      .isEqualTo(initialMessage);
    final byte[] wire = Llrp.encode(new Llrp.Message(Llrp.KEEPALIVE, 9, new byte[]{1, 2}));
    assertThat(Llrp.read(input(wire))).as("LLRP 2.0 round trip")
      .isEqualTo(new Llrp.Message(Llrp.KEEPALIVE, 9, new byte[]{1, 2}));
  }

  @Test
  void parsesHeaderIgnoringReservedBits() throws IOException {
    final byte[] wire = new byte[]{(byte) 0xEC, 0x3E, 0x00, 0x00, 0x00, 0x0A, 0x00, 0x00, 0x00, 0x09};

    final var msg = Llrp.read(input(wire));

    assertThat(msg.version()).isEqualTo(3);
    assertThat(msg.type()).isEqualTo(Llrp.KEEPALIVE);
  }

  @Test
  void statusCodeAndDescriptionSkipOtherParameters() {
    final byte[] other = Llrp.tlv(Llrp.P_UTC_TIMESTAMP, new Llrp.Bytes().u64(123).toBytes());
    final byte[] status = Llrp.llrpStatus(Llrp.M_FIELD_ERROR, "bad field");
    final byte[] body = new Llrp.Bytes().raw(other).raw(status).toBytes();

    assertThat(Llrp.statusCode(body)).as("status code after other parameter").isEqualTo(Llrp.M_FIELD_ERROR);
    assertThat(Llrp.statusDescription(body)).as("status description after other parameter").isEqualTo("bad field");
    assertThatThrownBy(() -> Llrp.statusCode(other)).as("missing status code")
      .isInstanceOf(IllegalArgumentException.class);
    assertThat(Llrp.statusDescription(other)).as("missing status description").isEmpty();
    assertThat(Llrp.statusCode(body, 0)).as("status code from offset").isEqualTo(Llrp.M_FIELD_ERROR);
    assertThat(Llrp.statusDescription(body, 0)).as("status description from offset").isEqualTo("bad field");
  }

  @Test
  void statusParsingRejectsMalformedTlvLengths() {
    assertThatThrownBy(() -> Llrp.statusCode(new byte[]{0, 0, 0, 0}))
      .as("zero-length status TLV").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("length");
    assertThatThrownBy(() -> Llrp.statusDescription(new byte[]{0, 0, 0, 0}))
      .as("zero-length status description TLV").isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("length");
    final byte[] shortStatus = Llrp.tlv(Llrp.P_LLRP_STATUS, new Llrp.Bytes().u16(0).toBytes());
    assertThatThrownBy(() -> Llrp.statusCode(shortStatus))
      .as("short LLRPStatus").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("short");
  }

  @Test
  void reportsConnectionEventSuccess() {
    final byte[] withoutConnection = Llrp.tlv(Llrp.P_READER_EVENT_NOTIFICATION_DATA,
      Llrp.tlv(Llrp.P_UTC_TIMESTAMP, new Llrp.Bytes().u64(0).toBytes()));
    final byte[] failedConnection = Llrp.tlv(Llrp.P_READER_EVENT_NOTIFICATION_DATA,
      Llrp.tlv(Llrp.P_CONNECTION_ATTEMPT_EVENT, new Llrp.Bytes().u16(1).toBytes()));

    assertThat(LlrpMessages.isConnectionSuccess(withoutConnection)).as("no connection event").isFalse();
    assertThat(LlrpMessages.isConnectionSuccess(failedConnection)).as("failed connection event").isFalse();
  }

  @Test
  void rejectsMissingRoSpecInAddRoSpec() {
    assertThatThrownBy(() -> LlrpMessages.roSpecIdFromAdd(new byte[4]))
      .as("ADD_ROSPEC without ROSpec").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ROSpec");
  }

  @Test
  void parsesTlvEpcData() {
    final byte[] epcData = Llrp.tlv(Llrp.P_EPC_DATA,
      new Llrp.Bytes().u16(96).raw(HEX.parseHex(EPC_HEX)).toBytes());
    final byte[] report = Llrp.tlv(Llrp.P_TAG_REPORT_DATA, epcData);

    assertThat(LlrpMessages.parseRoAccessReport(report)).as("parsed EPCData report")
      .containsExactly(new TagRead(EPC_HEX, 0, 0, 0, 1));
  }

  @Test
  void rejectsReportsWithoutEpcOrUnknownTv() {
    final byte[] withoutEpc = Llrp.tlv(Llrp.P_TAG_REPORT_DATA,
      Llrp.tv(Llrp.TV_ANTENNA_ID, new byte[]{0, 1}));
    assertThatThrownBy(() -> LlrpMessages.parseRoAccessReport(withoutEpc))
      .as("report without EPC").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("without EPC");

    final byte[] unknownTv = Llrp.tlv(Llrp.P_TAG_REPORT_DATA, Llrp.tv(20, new byte[]{0}));
    assertThatThrownBy(() -> LlrpMessages.parseRoAccessReport(unknownTv))
      .as("report with unknown TV").isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown TV");
  }
}
