package dev.jpje.rfidmqtt.epc;

import java.math.BigInteger;
import java.util.Optional;

/**
 * GS1 SGTIN-96 (EPC Tag Data Standard). Layout, 96 bits:
 * header(8)=0x30 | filter(3) | partition(3) | company prefix + item reference (44) | serial(38).
 */
public record Sgtin96(int filter, int partition, long companyPrefix, long itemReference, long serial) {

  public static final int HEADER = 0x30;
  // partition -> {company bits, company digits}; item bits = 44 - company bits
  private static final int[][] PARTITIONS = {{40, 12}, {37, 11}, {34, 10}, {30, 9}, {27, 8}, {24, 7}, {20, 6}};

  public Sgtin96 {
    if (filter < 0 || filter > 7 || partition < 0 || partition > 6) {
      throw new IllegalArgumentException("filter 0..7 and partition 0..6");
    }
    final int cBits = PARTITIONS[partition][0];
    if (companyPrefix >= (1L << cBits) || itemReference >= (1L << (44 - cBits)) || serial >= (1L << 38) || serial < 0) {
      throw new IllegalArgumentException("Field overflow for partition " + partition);
    }
  }

  /**
   * Bits used by the company prefix in a given partition (0..6).
   */
  public static int companyPrefixBits(final int partition) {
    return PARTITIONS[partition][0];
  }

  /**
   * Decimal digits of the company prefix in a given partition (0..6).
   */
  public static int companyPrefixDigits(final int partition) {
    return PARTITIONS[partition][1];
  }

  public static Sgtin96 fromHex(final String hex) {
    if (hex == null) {
      throw new IllegalArgumentException("EPC hex no puede ser nulo");
    }
    if (hex.matches(".*[^0-9A-Fa-f].*")) {
      throw new IllegalArgumentException("Caracteres no hexadecimales en EPC: " + hex);
    }
    final BigInteger value = new BigInteger(hex, 16);
    if (hex.length() != 24 || value.shiftRight(88).intValue() != HEADER) {
      throw new IllegalArgumentException("Not an SGTIN-96: " + hex);
    }
    final int filter = value.shiftRight(85).intValue() & 0x7;
    final int partition = value.shiftRight(82).intValue() & 0x7;
    if (partition > 6) {
      throw new IllegalArgumentException("Invalid partition " + partition);
    }
    final int cBits = PARTITIONS[partition][0];
    final long company = value.shiftRight(82 - cBits).longValue() & ((1L << cBits) - 1);
    final long item = value.shiftRight(38).longValue() & ((1L << (44 - cBits)) - 1);
    final long serial = value.longValue() & ((1L << 38) - 1);
    return new Sgtin96(filter, partition, company, item, serial);
  }

  public static Sgtin96 parse(final String spec) {
    final String[] parts = spec.trim().split("\\.");
    if (parts.length != 4) {
      throw new IllegalArgumentException("expected filter.prefix.item.serial: " + spec);
    }
    int partition = -1;
    for (int index = 0; index < PARTITIONS.length; index++) {
      if (PARTITIONS[index][1] == parts[1].length()) {
        partition = index;
      }
    }
    if (partition < 0) {
      throw new IllegalArgumentException("company prefix of 6..12 digits expected: " + spec);
    }
    return new Sgtin96(Integer.parseInt(parts[0]), partition, Long.parseLong(parts[1]),
      Long.parseLong(parts[2]), Long.parseLong(parts[3]));
  }

  public static Optional<Sgtin96> tryParse(final String input) {
    try {
      if (input == null || input.isEmpty()) {
        return Optional.empty();
      }
      if (input.matches("[0-9A-Fa-f]+") && input.length() == 24) {
        return Optional.of(fromHex(input));
      }
      return Optional.of(parse(input));
    } catch (final IllegalArgumentException _) {
      return Optional.empty();
    }
  }

  private static String pad(final long value, final int digits) {
    final String text = Long.toString(value);
    return "0".repeat(Math.max(0, digits - text.length())) + text;
  }

  public String toHex() {
    final int cBits = PARTITIONS[partition][0];
    final BigInteger value = BigInteger.valueOf(HEADER)
      .shiftLeft(3).or(BigInteger.valueOf(filter))
      .shiftLeft(3).or(BigInteger.valueOf(partition))
      .shiftLeft(cBits).or(BigInteger.valueOf(companyPrefix))
      .shiftLeft(44 - cBits).or(BigInteger.valueOf(itemReference))
      .shiftLeft(38).or(BigInteger.valueOf(serial));
    return "%024X".formatted(value);
  }

  public String tagUri() {
    final int cDigits = PARTITIONS[partition][1];
    return "urn:epc:tag:sgtin-96:%d.%s.%s.%d".formatted(filter,
      pad(companyPrefix, cDigits), pad(itemReference, 13 - cDigits), serial);
  }
}
