package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HexFormat;
import java.util.List;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

/**
 * Golden bytes from the LLRP 1.0.1 spec tables. No third-party toolkit: a wrong field order or
 * length shows up here instead of in front of a real reader.
 */
class LlrpWireFormatTest {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();

  @Test
  void messageCopiesPayloadOnEntryAndExit() {
    final byte[] raw = {1, 2};
    final var message = new Llrp.Message(Llrp.KEEPALIVE, 1, raw);
    raw[0] = 9;
    final byte[] returned = message.body();
    returned[1] = 9;
    assertThat(message.body()).containsExactly(1, 2);
  }

  @Test
  void headerAndStartRoSpecOnTheWire() {
    // 3 reservados + 3 version(1) + 10 tipo(22) | long 14 | id 42 | ROSpecID 1
    assertThat(HEX.formatHex(Llrp.encode(new Llrp.Message(Llrp.START_ROSPEC, 42, Llrp.roSpecIdBody(1)))))
        .isEqualTo("04160000000E0000002A00000001");
  }

  @Test
  void tagReportOnTheWire() {
    final var read = new TagRead("3074257BF7194E4000001A85", 3, -52, 1_700_000_000_000_000L, 4);
    final String wire = HEX.formatHex(LlrpMessages.roAccessReport(1, List.of(read)));

    // TagReportData (240, len 39) + TV: EPC-96(13) ROSpecID(9) AntennaID(1) PeakRSSI(6) FirstSeenUTC(2) TagSeenCount(8)
    assertThat(wire).isEqualTo(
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
    final var read = new TagRead("3074257BF7194E4000001A85", 3, -52, 1_700_000_000_000_000L, 4);
    assertThat(LlrpMessages.parseRoAccessReport(LlrpMessages.roAccessReport(1, List.of(read))))
        .containsExactly(read);
  }

  @Test
  void addRoSpecCarriesTheParameterTree() {
    final byte[] body = LlrpMessages.addRoSpecBody(7);
    assertThat(LlrpMessages.roSpecIdFromAdd(body)).isEqualTo(7);
    // ROSpec(177) contiene ROBoundarySpec(178), AISpec(183) y ROReportSpec(237)
    final String wire = HEX.formatHex(body);
    assertThat(wire)
      .startsWith("00B1") // 177
      .contains("00B2").contains("00B7").contains("00ED");
    assertThat(Llrp.readU32(body, 4)).isEqualTo(7); // el id va tras la cabecera TLV
  }

  @Test
  void inspectsTheRoSpecTreeAndRejectsMalformedAddRoSpec() {
    final var info = LlrpMessages.inspectAddRoSpec(LlrpMessages.addRoSpecBody(7));
    assertThat(info).isEqualTo(new LlrpMessages.RoSpecInfo(7, 0, 0, 0, 0, List.of(0), 1, 1, 1, 0, 0x9680));

    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(new byte[4]))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ROSpec");
    final byte[] wrongType = Llrp.tlv(Llrp.P_AISPEC, new Llrp.Bytes().u16(1).u16(0).toBytes());
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(wrongType))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("without ROSpec");
    final byte[] truncated = java.util.Arrays.copyOf(LlrpMessages.addRoSpecBody(7), 20);
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(truncated))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("length");
    final byte[] missingChildren = Llrp.tlv(Llrp.P_ROSPEC,
        new Llrp.Bytes().u32(1).u8(0).u8(0).toBytes());
    assertThatThrownBy(() -> LlrpMessages.inspectAddRoSpec(missingChildren))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ROBoundarySpec");
  }

  @Test
  void messagesCompareByIdentityAndContent() {
    final byte[] body = Llrp.roSpecIdBody(1);
    final var message = new Llrp.Message(Llrp.START_ROSPEC, 7, body);
    final var same = new Llrp.Message(Llrp.START_ROSPEC, 7, Llrp.roSpecIdBody(1));

    assertThat(message)
        .isEqualTo(same)
        .hasSameHashCodeAs(same)
        .isNotEqualTo(new Llrp.Message(Llrp.STOP_ROSPEC, 7, body))
        .isNotEqualTo(new Llrp.Message(Llrp.START_ROSPEC, 8, body))
        .isNotEqualTo(new Llrp.Message(Llrp.START_ROSPEC, 7, new byte[]{1}));
    assertThat(message.toString()).contains("type=" + Llrp.START_ROSPEC, "id=7");
  }

  @Test
  void readRejectsBadVersionAndLengthAndAcceptsValidMessages() throws IOException {
    assertThatThrownBy(() -> Llrp.read(input(0, 0)))
        .isInstanceOf(IOException.class).hasMessageContaining("version");
    assertThatThrownBy(() -> Llrp.read(input(0x04, 0x16, 0x00, 0x00, 0x00, 0x05)))
        .isInstanceOf(IOException.class).hasMessageContaining("length");
    assertThatThrownBy(() -> Llrp.read(input(0x04, 0x16, 0x00, 0x10, 0x00, 0x01)))
        .isInstanceOf(IOException.class).hasMessageContaining("length");

    final byte[] wire = Llrp.encode(new Llrp.Message(Llrp.KEEPALIVE, 9, new byte[]{1, 2}));
    assertThat(Llrp.read(input(wire))).isEqualTo(new Llrp.Message(Llrp.KEEPALIVE, 9, new byte[]{1, 2}));
  }

  @Test
  void statusCodeAndDescriptionSkipOtherParameters() {
    final byte[] other = Llrp.tlv(Llrp.P_UTC_TIMESTAMP, new Llrp.Bytes().u64(123).toBytes());
    final byte[] status = Llrp.llrpStatus(Llrp.M_FIELD_ERROR, "bad field");
    final byte[] body = new Llrp.Bytes().raw(other).raw(status).toBytes();

    assertThat(Llrp.statusCode(body)).isEqualTo(Llrp.M_FIELD_ERROR);
    assertThat(Llrp.statusDescription(body)).isEqualTo("bad field");
    assertThatThrownBy(() -> Llrp.statusCode(other)).isInstanceOf(IllegalArgumentException.class);
    assertThat(Llrp.statusDescription(other)).isEmpty();
  }

  @Test
  void connectionEventAndAddRoSpecErrorsAreReported() {
    final byte[] withoutConnection = Llrp.tlv(Llrp.P_READER_EVENT_NOTIFICATION_DATA,
        Llrp.tlv(Llrp.P_UTC_TIMESTAMP, new Llrp.Bytes().u64(0).toBytes()));
    final byte[] failedConnection = Llrp.tlv(Llrp.P_READER_EVENT_NOTIFICATION_DATA,
        Llrp.tlv(Llrp.P_CONNECTION_ATTEMPT_EVENT, new Llrp.Bytes().u16(1).toBytes()));

    assertThat(LlrpMessages.isConnectionSuccess(withoutConnection)).isFalse();
    assertThat(LlrpMessages.isConnectionSuccess(failedConnection)).isFalse();
    assertThatThrownBy(() -> LlrpMessages.roSpecIdFromAdd(new byte[4]))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ROSpec");
  }

  @Test
  void parsesTlvEpcDataAndRejectsReportsWithoutEpcOrWithUnknownTv() {
    final String hex = "3074257BF7194E4000001A85";
    final byte[] epcData = Llrp.tlv(Llrp.P_EPC_DATA,
        new Llrp.Bytes().u16(96).raw(HEX.parseHex(hex)).toBytes());
    final byte[] report = Llrp.tlv(Llrp.P_TAG_REPORT_DATA, epcData);
    assertThat(LlrpMessages.parseRoAccessReport(report))
        .containsExactly(new TagRead(hex, 0, 0, 0, 1));

    final byte[] withoutEpc = Llrp.tlv(Llrp.P_TAG_REPORT_DATA,
        Llrp.tv(Llrp.TV_ANTENNA_ID, new byte[]{0, 1}));
    assertThatThrownBy(() -> LlrpMessages.parseRoAccessReport(withoutEpc))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("without EPC");

    final byte[] unknownTv = Llrp.tlv(Llrp.P_TAG_REPORT_DATA, Llrp.tv(20, new byte[]{0}));
    assertThatThrownBy(() -> LlrpMessages.parseRoAccessReport(unknownTv))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown TV");
  }

  private static DataInputStream input(final int... values) {
    final byte[] bytes = new byte[values.length];
    for (int index = 0; index < values.length; index++) {
      bytes[index] = (byte) values[index];
    }
    return input(bytes);
  }

  private static DataInputStream input(final byte[] bytes) {
    return new DataInputStream(new ByteArrayInputStream(bytes));
  }
}
