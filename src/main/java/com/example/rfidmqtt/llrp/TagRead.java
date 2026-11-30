package com.example.rfidmqtt.llrp;

/**
 * One tag observation, as carried by an LLRP TagReportData parameter.
 * tid/user are filled by the emulator when memory reads are enabled; a real reader needs an
 * AccessSpec (C1G2 Read) to put them in the report.
 */
public record TagRead(String epcHex, int antennaId, int peakRssi, long firstSeenUtcMicros, int seenCount,
                      String tid, String user) {

  public TagRead(String epcHex, int antennaId, int peakRssi, long firstSeenUtcMicros, int seenCount) {
    this(epcHex, antennaId, peakRssi, firstSeenUtcMicros, seenCount, null, null);
  }
}