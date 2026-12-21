package dev.jpje.rfidmqtt.epc;

import java.math.BigInteger;

/**
 * GS1 SGTIN-96 (EPC Tag Data Standard). Layout, 96 bits:
 * header(8)=0x30 | filter(3) | partition(3) | company prefix + item reference (44) | serial(38).
 */
public record Sgtin96(int filter, int partition, long companyPrefix, long itemReference, long serial) {

  public static final int HEADER = 0x30;
  // partition -> {company bits, company digits}; item bits = 44 - company bits
  private static final int[][] PARTITIONS = {{40, 12}, {37, 11}, {34, 10}, {30, 9}, {27, 8}, {24, 7}, {20, 6}};

  /** Bits used by the company prefix in a given partition (0..6). */
  public static int companyPrefixBits(int partition) {
    return PARTITIONS[partition][0];
  }

  /** Decimal digits of the company prefix in a given partition (0..6). */
  public static int companyPrefixDigits(int partition) {
    return PARTITIONS[partition][1];
  }

  public Sgtin96 {
    if (filter < 0 || filter > 7 || partition < 0 || partition > 6) {
      throw new IllegalArgumentException("filter 0..7 and partition 0..6");
    }
    int cBits = PARTITIONS[partition][0];
    if (companyPrefix >= (1L << cBits) || itemReference >= (1L << (44 - cBits)) || serial >= (1L << 38) || serial < 0) {
      throw new IllegalArgumentException("Field overflow for partition " + partition);
    }
  }

  public String toHex() {
    int cBits = PARTITIONS[partition][0];
    BigInteger v = BigInteger.valueOf(HEADER)
        .shiftLeft(3).or(BigInteger.valueOf(filter))
        .shiftLeft(3).or(BigInteger.valueOf(partition))
        .shiftLeft(cBits).or(BigInteger.valueOf(companyPrefix))
        .shiftLeft(44 - cBits).or(BigInteger.valueOf(itemReference))
        .shiftLeft(38).or(BigInteger.valueOf(serial));
    return "%024X".formatted(v);
  }

  public static Sgtin96 fromHex(String hex) {
    BigInteger v = new BigInteger(hex, 16);
    if (hex.length() != 24 || v.shiftRight(88).intValue() != HEADER) {
      throw new IllegalArgumentException("Not an SGTIN-96: " + hex);
    }
    int filter = v.shiftRight(85).intValue() & 0x7;
    int partition = v.shiftRight(82).intValue() & 0x7;
    if (partition > 6) {
      throw new IllegalArgumentException("Invalid partition " + partition);
    }
    int cBits = PARTITIONS[partition][0];
    long company = v.shiftRight(82 - cBits).longValue() & ((1L << cBits) - 1);
    long item = v.shiftRight(38).longValue() & ((1L << (44 - cBits)) - 1);
    long serial = v.longValue() & ((1L << 38) - 1);
    return new Sgtin96(filter, partition, company, item, serial);
  }

  public String tagUri() {
    int cDigits = PARTITIONS[partition][1];
    return "urn:epc:tag:sgtin-96:%d.%s.%s.%d".formatted(filter,
        pad(companyPrefix, cDigits), pad(itemReference, 13 - cDigits), serial);
  }

  private static String pad(long value, int digits) {
    String s = Long.toString(value);
    return "0".repeat(Math.max(0, digits - s.length())) + s;
  }

  /** Parses "filter.CompanyPrefix.ItemReference.Serial"; the partition follows from the prefix length. */
  public static Sgtin96 parse(String spec) {
    String[] p = spec.trim().split("\\.");
    if (p.length != 4) {
      throw new IllegalArgumentException("expected filter.prefix.item.serial: " + spec);
    }
    int partition = -1;
    for (int i = 0; i < PARTITIONS.length; i++) {
      if (PARTITIONS[i][1] == p[1].length()) {
        partition = i;
      }
    }
    if (partition < 0) {
      throw new IllegalArgumentException("company prefix of 6..12 digits expected: " + spec);
    }
    return new Sgtin96(Integer.parseInt(p[0]), partition, Long.parseLong(p[1]),
        Long.parseLong(p[2]), Long.parseLong(p[3]));
  }
}
