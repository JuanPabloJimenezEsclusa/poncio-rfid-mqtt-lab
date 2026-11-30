package com.example.rfidmqtt.llrp;

import static com.example.rfidmqtt.llrp.Llrp.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Builders and parsers for the LLRP messages used by the lab. */
public final class LlrpMessages {

  private LlrpMessages() {}

  private static final HexFormat HEX = HexFormat.of().withUpperCase();

  /**
   * ADD_ROSPEC with one ROSpec: start on START_ROSPEC (Null trigger), run until STOP_ROSPEC,
   * all antennas (id 0), EPC Gen2 inventory, report EPC + ROSpecID + antenna + RSSI + first seen + count.
   */
  public static byte[] addRoSpecBody(long roSpecId) {
    byte[] startTrigger = tlv(P_ROSPEC_START_TRIGGER, new Bytes().u8(0).toBytes());          // 0 = Null
    byte[] stopTrigger = tlv(P_ROSPEC_STOP_TRIGGER, new Bytes().u8(0).u32(0).toBytes());      // 0 = Null
    byte[] boundary = tlv(P_RO_BOUNDARY_SPEC, startTrigger, stopTrigger);
    byte[] aiStop = tlv(P_AISPEC_STOP_TRIGGER, new Bytes().u8(0).u32(0).toBytes());
    byte[] inventory = tlv(P_INVENTORY_PARAMETER_SPEC, new Bytes().u16(1).u8(1).toBytes());   // 1 = EPC C1G2
    byte[] aiSpec = tlv(P_AISPEC, new Bytes().u16(1).u16(0).toBytes(), aiStop, inventory);   // 1 antenna id: 0 = all
    // bits: ROSpecID(15) AntennaID(12) PeakRSSI(10) FirstSeenTimestamp(9) TagSeenCount(7)
    int selector = 0x8000 | 0x1000 | 0x0400 | 0x0200 | 0x0080;
    byte[] content = tlv(P_TAG_REPORT_CONTENT_SELECTOR, new Bytes().u16(selector).toBytes());
    byte[] report = tlv(P_RO_REPORT_SPEC, new Bytes().u8(1).u16(0).toBytes(), content);       // 1 = upon N tags or end of AISpec
    return tlv(P_ROSPEC, new Bytes().u32(roSpecId).u8(0).u8(0).toBytes(), boundary, aiSpec, report);
  }

  /** Extracts the ROSpecID from an ADD_ROSPEC body (ROSpec TLV header = 4 bytes). */
  public static long roSpecIdFromAdd(byte[] body) {
    int type = ByteBuffer.wrap(body).getShort() & 0x3FF;
    if (type != P_ROSPEC) {
      throw new IllegalArgumentException("ADD_ROSPEC without ROSpec parameter");
    }
    return readU32(body, 4);
  }

  public static byte[] readerEventConnectionSuccess() {
    long micros = System.currentTimeMillis() * 1000;
    return tlv(P_READER_EVENT_NOTIFICATION_DATA,
        tlv(P_UTC_TIMESTAMP, new Bytes().u64(micros).toBytes()),
        tlv(P_CONNECTION_ATTEMPT_EVENT, new Bytes().u16(0).toBytes())); // 0 = Success
  }

  /** True if a READER_EVENT_NOTIFICATION body has ConnectionAttemptEvent = Success. */
  public static boolean isConnectionSuccess(byte[] body) {
    ByteBuffer b = ByteBuffer.wrap(body);
    b.position(4); // inside ReaderEventNotificationData
    while (b.remaining() >= 4) {
      int type = b.getShort() & 0x3FF;
      int len = b.getShort() & 0xFFFF;
      if (type == P_CONNECTION_ATTEMPT_EVENT) {
        return (b.getShort() & 0xFFFF) == 0;
      }
      b.position(b.position() + len - 4);
    }
    return false;
  }

  public static byte[] roAccessReport(long roSpecId, List<TagRead> reads) {
    var body = new Bytes();
    for (TagRead r : reads) {
      body.raw(tlv(P_TAG_REPORT_DATA,
          tv(TV_EPC_96, HEX.parseHex(r.epcHex())),
          tv(TV_ROSPEC_ID, new Bytes().u32(roSpecId).toBytes()),
          tv(TV_ANTENNA_ID, new Bytes().u16(r.antennaId()).toBytes()),
          tv(TV_PEAK_RSSI, new Bytes().u8(r.peakRssi()).toBytes()),
          tv(TV_FIRST_SEEN_UTC, new Bytes().u64(r.firstSeenUtcMicros()).toBytes()),
          tv(TV_TAG_SEEN_COUNT, new Bytes().u16(r.seenCount()).toBytes())));
    }
    return body.toBytes();
  }

  /** Parses every TagReportData in an RO_ACCESS_REPORT. Accepts EPC-96 (TV) and EPCData (TLV). */
  public static List<TagRead> parseRoAccessReport(byte[] body) {
    List<TagRead> out = new ArrayList<>();
    ByteBuffer b = ByteBuffer.wrap(body);
    while (b.remaining() >= 4) {
      int type = b.getShort() & 0x3FF;
      int len = b.getShort() & 0xFFFF;
      int end = b.position() + len - 4;
      if (type == P_TAG_REPORT_DATA) {
        out.add(parseTagReportData(b, end));
      }
      b.position(end);
    }
    return out;
  }

  private static TagRead parseTagReportData(ByteBuffer b, int end) {
    String epc = null;
    int antenna = 0;
    int rssi = 0;
    long firstSeen = 0;
    int count = 1;
    while (b.position() < end) {
      int h = b.get(b.position()) & 0xFF;
      if ((h & 0x80) != 0) { // TV
        b.get();
        int tvType = h & 0x7F;
        if (tvType >= TV_LEN.length) {
          throw new IllegalArgumentException("Unknown TV parameter " + tvType);
        }
        byte[] v = new byte[TV_LEN[tvType]];
        b.get(v);
        ByteBuffer vb = ByteBuffer.wrap(v);
        switch (tvType) {
          case TV_EPC_96 -> epc = HEX.formatHex(v);
          case TV_ANTENNA_ID -> antenna = vb.getShort() & 0xFFFF;
          case TV_PEAK_RSSI -> rssi = vb.get();
          case TV_FIRST_SEEN_UTC -> firstSeen = vb.getLong();
          case TV_TAG_SEEN_COUNT -> count = vb.getShort() & 0xFFFF;
          default -> { /* ignored field */ }
        }
      } else { // TLV
        int type = b.getShort() & 0x3FF;
        int len = b.getShort() & 0xFFFF;
        int pEnd = b.position() + len - 4;
        if (type == P_EPC_DATA) {
          int bits = b.getShort() & 0xFFFF;
          byte[] v = new byte[(bits + 7) / 8];
          b.get(v);
          epc = HEX.formatHex(v);
        }
        b.position(pEnd);
      }
    }
    if (epc == null) {
      throw new IllegalArgumentException("TagReportData without EPC");
    }
    return new TagRead(epc, antenna, rssi, firstSeen, count);
  }
}
