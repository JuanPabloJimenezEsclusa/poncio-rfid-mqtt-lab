package dev.jpje.rfidmqtt.learning;

import java.math.BigInteger;
import java.util.List;
import java.util.Locale;

import dev.jpje.rfidmqtt.epc.Sgtin96;

/**
 * Explains a 96-bit EPC in the same terms as the SGTIN-96 diagram of the lab:
 * header, filter, partition, company prefix, item reference and serial.
 */
public class EpcLearningService {

  public record BitSegment(
      String name,
      int startBit,
      int endBit,
      String binary,
      String value,
      String description) {
  }

  public record EpcExplanation(
      String input,
      String hex,
      boolean sgtin96,
      String error,
      Integer header,
      Integer filter,
      Integer partition,
      Integer companyPrefixBits,
      Integer companyPrefixDigits,
      Long companyPrefix,
      Long itemReference,
      Long serial,
      String tagUri,
      String binary,
      List<BitSegment> segments) {

    public EpcExplanation {
      segments = segments == null ? List.of() : List.copyOf(segments);
    }
  }

  public EpcExplanation explain(final String rawHex) {
    if (rawHex == null) {
      throw new IllegalArgumentException("Indica un EPC hexadecimal");
    }
    final String hex = rawHex.replaceAll("[\\s:]", "").toUpperCase(Locale.ROOT);
    if (!hex.matches("[0-9A-F]{24}")) {
      throw new IllegalArgumentException("Un EPC tiene exactamente 24 dígitos hexadecimales (96 bits)");
    }
    final String binary = "%96s".formatted(new BigInteger(hex, 16).toString(2)).replace(' ', '0');
    try {
      final Sgtin96 sgtin = Sgtin96.fromHex(hex);
      final int companyBits = Sgtin96.companyPrefixBits(sgtin.partition());
      final int companyDigits = Sgtin96.companyPrefixDigits(sgtin.partition());
      final List<BitSegment> segments = segments(sgtin, binary, companyBits, companyDigits);
      return new EpcExplanation(rawHex, hex, true, null, Sgtin96.HEADER, sgtin.filter(),
          sgtin.partition(), companyBits, companyDigits, sgtin.companyPrefix(), sgtin.itemReference(),
          sgtin.serial(), sgtin.tagUri(), binary, segments);
    } catch (final IllegalArgumentException exception) {
      return new EpcExplanation(rawHex, hex, false, exception.getMessage(), null, null, null, null, null,
          null, null, null, null, binary, List.of());
    }
  }

  private static List<BitSegment> segments(final Sgtin96 sgtin, final String binary,
                                           final int companyBits, final int companyDigits) {
    final int itemStart = 14 + companyBits;
    return List.of(
        new BitSegment("Header", 0, 8, binary.substring(0, 8), "0x30",
            "Cabecera GS1 que identifica un SGTIN-96"),
        new BitSegment("Filter", 8, 11, binary.substring(8, 11), String.valueOf(sgtin.filter()),
            "Filtro logístico: 0..7 según el tipo de unidad"),
        new BitSegment("Partition", 11, 14, binary.substring(11, 14), String.valueOf(sgtin.partition()),
            "Reparte los 44 bits entre prefijo de empresa y referencia de artículo"),
        new BitSegment("Company prefix", 14, itemStart, binary.substring(14, itemStart),
            String.valueOf(sgtin.companyPrefix()), companyBits + " bits · " + companyDigits + " dígitos"),
        new BitSegment("Item reference", itemStart, 58, binary.substring(itemStart, 58),
            String.valueOf(sgtin.itemReference()), (44 - companyBits) + " bits"),
        new BitSegment("Serial", 58, 96, binary.substring(58, 96), String.valueOf(sgtin.serial()),
            "38 bits: identifica una unidad concreta"));
  }
}
