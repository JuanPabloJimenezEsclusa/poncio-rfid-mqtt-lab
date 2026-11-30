package com.example.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.rfidmqtt.llrp.Llrp;
import com.example.rfidmqtt.llrp.LlrpMessages;
import com.example.rfidmqtt.llrp.TagRead;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Golden bytes from the LLRP 1.0.1 spec tables. No third-party toolkit: a wrong field order or
 * length shows up here instead of in front of a real reader.
 */
class LlrpWireFormatTest {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();

  @Test
  void headerAndStartRoSpecOnTheWire() {
    // 3 reservados + 3 version(1) + 10 tipo(22) | long 14 | id 42 | ROSpecID 1
    assertThat(HEX.formatHex(Llrp.encode(new Llrp.Message(Llrp.START_ROSPEC, 42, Llrp.roSpecIdBody(1)))))
        .isEqualTo("04160000000E0000002A00000001");
  }

  @Test
  void tagReportOnTheWire() {
    var read = new TagRead("3074257BF7194E4000001A85", 3, -52, 1_700_000_000_000_000L, 4);
    String wire = HEX.formatHex(LlrpMessages.roAccessReport(1, List.of(read)));

    // TagReportData (240, len 39) + TV: EPC-96(13) ROSpecID(9) AntennaID(1) PeakRSSI(6)
    //                                  FirstSeenUTC(2) TagSeenCount(8)
    assertThat(wire).isEqualTo(
        "00F00027"                          // TLV cabecera: tipo 240, longitud 39
            + "8D3074257BF7194E4000001A85"   // EPC-96: 12 bytes
            + "8900000001"                  // ROSpecID = 1
            + "810003"                      // AntennaID = 3
            + "86CC"                        // PeakRSSI = -52 (0xCC)
            + "8200060A24181E4000"        // FirstSeenUTC = 1700000000000000 µs
            + "880004");                    // TagSeenCount = 4
  }

  @Test
  void ourReportParsesBackToTheSameTag() {
    var read = new TagRead("3074257BF7194E4000001A85", 3, -52, 1_700_000_000_000_000L, 4);
    assertThat(LlrpMessages.parseRoAccessReport(LlrpMessages.roAccessReport(1, List.of(read))))
        .containsExactly(read);
  }

  @Test
  void addRoSpecCarriesTheParameterTree() {
    byte[] body = LlrpMessages.addRoSpecBody(7);
    assertThat(LlrpMessages.roSpecIdFromAdd(body)).isEqualTo(7);
    // ROSpec(177) contiene ROBoundarySpec(178), AISpec(183) y ROReportSpec(237)
    String wire = HEX.formatHex(body);
    assertThat(wire).startsWith("00B1"); // 177
    assertThat(wire).contains("00B2").contains("00B7").contains("00ED");
    assertThat(Llrp.readU32(body, 4)).isEqualTo(7); // el id va tras la cabecera TLV
  }
}