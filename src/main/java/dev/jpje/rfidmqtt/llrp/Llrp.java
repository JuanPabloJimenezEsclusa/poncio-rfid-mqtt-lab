package dev.jpje.rfidmqtt.llrp;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

import org.jspecify.annotations.NonNull;

/**
 * Minimal LLRP 2.0 binary codec (GS1 Low Level Reader Protocol).
 * Message = 10-byte header (3 reserved bits, 3-bit version, 10-bit type, u32 length, u32 id) + body.
 * Only the subset needed for inventory (version negotiation, ROSpec lifecycle and filter,
 * SET_READER_CONFIG power, reports, keepalive, close) is implemented.
 * Version field: 1 = initial session, 2 = version negotiation, 3 = LLRP 2.0.
 */
public final class Llrp {

  public static final int INITIAL_VERSION = 1;
  public static final int NEGOTIATION_VERSION = 2;
  public static final int VERSION = 3;

  public static final int HEADER_LEN = 10;
  public static final int MAX_MESSAGE_LEN = 1 << 20; // guard against garbage on the socket

  // Message types
  public static final int SET_READER_CONFIG = 3;
  public static final int CLOSE_CONNECTION_RESPONSE = 4;
  public static final int SET_READER_CONFIG_RESPONSE = 13;
  public static final int CLOSE_CONNECTION = 14;
  public static final int ADD_ROSPEC = 20;
  public static final int DELETE_ROSPEC = 21;
  public static final int START_ROSPEC = 22;
  public static final int STOP_ROSPEC = 23;
  public static final int ENABLE_ROSPEC = 24;
  public static final int DISABLE_ROSPEC = 25;
  public static final int ADD_ROSPEC_RESPONSE = 30;
  public static final int DELETE_ROSPEC_RESPONSE = 31;
  public static final int START_ROSPEC_RESPONSE = 32;
  public static final int STOP_ROSPEC_RESPONSE = 33;
  public static final int ENABLE_ROSPEC_RESPONSE = 34;
  public static final int DISABLE_ROSPEC_RESPONSE = 35;
  public static final int GET_SUPPORTED_VERSION = 46;
  public static final int SET_PROTOCOL_VERSION = 47;
  public static final int GET_SUPPORTED_VERSION_RESPONSE = 56;
  public static final int SET_PROTOCOL_VERSION_RESPONSE = 57;
  public static final int RO_ACCESS_REPORT = 61;
  public static final int KEEPALIVE = 62;
  public static final int READER_EVENT_NOTIFICATION = 63;
  public static final int KEEPALIVE_ACK = 72;
  public static final int ERROR_MESSAGE = 100;

  // TLV parameter types
  public static final int P_UTC_TIMESTAMP = 128;
  public static final int P_ROSPEC = 177;
  public static final int P_RO_BOUNDARY_SPEC = 178;
  public static final int P_ROSPEC_START_TRIGGER = 179;
  public static final int P_ROSPEC_STOP_TRIGGER = 182;
  public static final int P_AISPEC = 183;
  public static final int P_AISPEC_STOP_TRIGGER = 184;
  public static final int P_INVENTORY_PARAMETER_SPEC = 186;
  public static final int P_ANTENNA_CONFIGURATION = 222;
  public static final int P_RF_TRANSMITTER = 224;
  public static final int P_RO_REPORT_SPEC = 237;
  public static final int P_TAG_REPORT_CONTENT_SELECTOR = 238;
  public static final int P_TAG_REPORT_DATA = 240;
  public static final int P_EPC_DATA = 241;
  public static final int P_READER_EVENT_NOTIFICATION_DATA = 246;
  public static final int P_CONNECTION_ATTEMPT_EVENT = 256;
  public static final int P_LLRP_STATUS = 287;
  public static final int P_C1G2_INVENTORY_COMMAND = 330;
  public static final int P_C1G2_FILTER = 331;
  public static final int P_C1G2_TAG_INVENTORY_MASK = 332;
  public static final int P_C1G2_TAG_INVENTORY_STATE_UNAWARE_FILTER_ACTION = 334;

  // TV parameter types (1-byte header with the high bit set, fixed length value)
  public static final int TV_ANTENNA_ID = 1;
  public static final int TV_FIRST_SEEN_UTC = 2;
  public static final int TV_PEAK_RSSI = 6;
  public static final int TV_TAG_SEEN_COUNT = 8;
  public static final int TV_ROSPEC_ID = 9;
  public static final int TV_EPC_96 = 13;

  // Status codes
  public static final int M_SUCCESS = 0;
  public static final int M_FIELD_ERROR = 101;
  public static final int M_UNSUPPORTED_MESSAGE = 109;
  public static final int M_UNSUPPORTED_VERSION = 110;
  public static final int M_UNEXPECTED_MESSAGE = 112;

  /**
   * Value length of each TV parameter (LLRP spec, section 17.2.3). Index = TV type.
   */
  static final int[] TV_LEN = {0, 2, 8, 8, 8, 8, 1, 2, 2, 4, 2, 2, 2, 12, 2, 2, 4};

  private Llrp() {
  }

  public static boolean isSupportedVersion(final int version) {
    return version == INITIAL_VERSION || version == NEGOTIATION_VERSION || version == VERSION;
  }

  public static boolean isValidVersionForMessage(final int version, final int type) {
    return switch (type) {
      case SET_PROTOCOL_VERSION, SET_PROTOCOL_VERSION_RESPONSE -> version == NEGOTIATION_VERSION;
      case GET_SUPPORTED_VERSION, GET_SUPPORTED_VERSION_RESPONSE ->
        version == NEGOTIATION_VERSION || version == VERSION;
      default -> version == INITIAL_VERSION || version == VERSION;
    };
  }

  public static void write(final OutputStream out, final Message message) throws IOException {
    if (!isSupportedVersion(message.version())) {
      throw new IllegalArgumentException("Unsupported LLRP version " + message.version());
    }
    final ByteBuffer buffer = ByteBuffer.allocate(HEADER_LEN + message.body().length);
    buffer.putShort((short) ((message.version() << 10) | message.type()));
    buffer.putInt(HEADER_LEN + message.body().length);
    buffer.putInt(message.id());
    buffer.put(message.body());
    out.write(buffer.array());
    out.flush();
  }

  public static Message read(final DataInputStream in) throws IOException {
    final int first = in.readUnsignedShort();
    final int version = (first >> 10) & 0x7;
    if (!isSupportedVersion(version)) {
      throw new IOException("Unsupported LLRP version " + version);
    }
    final long len = in.readInt() & 0xFFFFFFFFL;
    if (len < HEADER_LEN || len > MAX_MESSAGE_LEN) {
      throw new IOException("Invalid LLRP message length " + len);
    }
    final int id = in.readInt();
    final byte[] body = new byte[(int) len - HEADER_LEN];
    in.readFully(body);
    return new Message(version, first & 0x3FF, id, body);
  }

  public static byte[] encode(final Message message) {
    final var out = new ByteArrayOutputStream();
    try {
      write(out, message);
    } catch (final IOException exception) {
      throw new IllegalStateException(exception);
    }
    return out.toByteArray();
  }

  /**
   * TLV parameter: 6 reserved bits + 10-bit type, u16 total length, value.
   */
  public static byte[] tlv(final int type, final byte[]... parts) {
    final var body = new Bytes();
    for (final byte[] part : parts) {
      body.raw(part);
    }
    final byte[] value = body.toBytes();
    return new Bytes().u16(type & 0x3FF).u16(4 + value.length).raw(value).toBytes();
  }

  /**
   * TV parameter: 1 bit set + 7-bit type, then the value (fixed length per type).
   */
  public static byte[] tv(final int type, final byte[] value) {
    return new Bytes().u8(0x80 | type).raw(value).toBytes();
  }

  public static byte[] llrpStatus(final int code, final String description) {
    final byte[] descriptionBytes = description.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    return tlv(P_LLRP_STATUS, new Bytes().u16(code).u16(descriptionBytes.length).raw(descriptionBytes).toBytes());
  }

  /**
   * Reads the LLRPStatus code from a response body (first parameter by spec).
   */
  public static int statusCode(final byte[] body) {
    return statusCode(body, 0);
  }

  /**
   * Reads the LLRPStatus code from a response body starting at a parameter offset.
   */
  public static int statusCode(final byte[] body, final int offset) {
    final LlrpStatus status = findLlrpStatus(body, offset);
    if (status == null) {
      throw new IllegalArgumentException("No LLRPStatus parameter in body");
    }
    return status.code();
  }

  /**
   * Reads the LLRPStatus description (maybe empty) from a response body.
   */
  public static String statusDescription(final byte[] body) {
    return statusDescription(body, 0);
  }

  /**
   * Reads the LLRPStatus description (maybe empty) from a response body at a parameter offset.
   */
  public static String statusDescription(final byte[] body, final int offset) {
    final LlrpStatus status = findLlrpStatus(body, offset);
    return status == null ? "" : status.description();
  }

  /**
   * Body of START/STOP/ENABLE/DISABLE/DELETE_ROSPEC: only the ROSpecID.
   */
  public static byte[] roSpecIdBody(final long roSpecId) {
    return new Bytes().u32(roSpecId).toBytes();
  }

  public static long readU32(final byte[] body, final int offset) {
    return ByteBuffer.wrap(body, offset, 4).getInt() & 0xFFFFFFFFL;
  }

  private static LlrpStatus findLlrpStatus(final byte[] body, final int offset) {
    final ByteBuffer buffer = ByteBuffer.wrap(body);
    buffer.position(offset);
    while (buffer.remaining() >= 4) {
      final int type = buffer.getShort() & 0x3FF;
      final int len = buffer.getShort() & 0xFFFF;
      if (len < 4 || len - 4 > buffer.remaining()) {
        throw new IllegalArgumentException("Invalid LLRP parameter length " + len);
      }
      if (type == P_LLRP_STATUS) {
        if (len < 8) {
          throw new IllegalArgumentException("LLRPStatus too short: " + len + " bytes");
        }
        final int code = buffer.getShort() & 0xFFFF;
        final int textLen = buffer.getShort() & 0xFFFF;
        final byte[] text = new byte[Math.min(textLen, len - 8)];
        buffer.get(text);
        return new LlrpStatus(code, new String(text, java.nio.charset.StandardCharsets.UTF_8));
      }
      buffer.position(buffer.position() + len - 4);
    }
    return null;
  }

  public record Message(int version, int type, int id, byte[] body) {

    public Message(final int type, final int id, final byte[] body) {
      this(VERSION, type, id, body);
    }

    public Message {
      body = body == null ? new byte[0] : body.clone();
    }

    @Override
    public byte[] body() {
      return body.clone();
    }

    @Override
    public boolean equals(final Object other) {
      return other instanceof Message(
        final int otherVersion, final int otherType,
        final int otherId, final byte[] otherBody
      )
        && version == otherVersion && type == otherType && id == otherId
        && Arrays.equals(body, otherBody);
    }

    @Override
    public int hashCode() {
      return 31 * (31 * (31 * Integer.hashCode(version) + Integer.hashCode(type))
        + Integer.hashCode(id)) + Arrays.hashCode(body);
    }

    @Override
    public @NonNull String toString() {
      return "Message[version=" + version + ", type=" + type + ", id=" + id
        + ", body=" + Arrays.toString(body) + "]";
    }
  }

  /**
   * Tiny big-endian builder for parameter bodies.
   */
  public static final class Bytes {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public Bytes u8(final int value) {
      out.write(value);
      return this;
    }

    public Bytes u16(final int value) {
      u8(value >> 8);
      return u8(value);
    }

    public Bytes u32(final long value) {
      u16((int) (value >> 16));
      return u16((int) value);
    }

    public Bytes u64(final long value) {
      u32(value >>> 32);
      return u32(value);
    }

    public Bytes raw(final byte[] value) {
      out.writeBytes(value);
      return this;
    }

    public byte[] toBytes() {
      return out.toByteArray();
    }
  }

  private record LlrpStatus(int code, String description) {
  }
}
