package dev.jpje.rfidmqtt.llrp;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

import org.jspecify.annotations.NonNull;

/**
 * Minimal LLRP 1.0.1 binary codec (EPCglobal Low Level Reader Protocol).
 * Message = 10-byte header (3 reserved bits, 3-bit version, 10-bit type, u32 length, u32 id) + body.
 * Only the subset needed for inventory (ROSpec lifecycle, reports, keepalive, close) is implemented.
 */
public final class Llrp {

  private Llrp() {
  }

  public static final int VERSION = 1;
  public static final int HEADER_LEN = 10;
  public static final int MAX_MESSAGE_LEN = 1 << 20; // guard against garbage on the socket

  // Message types
  public static final int CLOSE_CONNECTION_RESPONSE = 4;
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
  public static final int P_RO_REPORT_SPEC = 237;
  public static final int P_TAG_REPORT_CONTENT_SELECTOR = 238;
  public static final int P_TAG_REPORT_DATA = 240;
  public static final int P_EPC_DATA = 241;
  public static final int P_READER_EVENT_NOTIFICATION_DATA = 246;
  public static final int P_CONNECTION_ATTEMPT_EVENT = 256;
  public static final int P_LLRP_STATUS = 287;

  // TV parameter types (1-byte header with the high bit set, fixed length value)
  public static final int TV_ANTENNA_ID = 1;
  public static final int TV_FIRST_SEEN_UTC = 2;
  public static final int TV_PEAK_RSSI = 6;
  public static final int TV_TAG_SEEN_COUNT = 8;
  public static final int TV_ROSPEC_ID = 9;
  public static final int TV_EPC_96 = 13;

  /**
   * Value length of each TV parameter (LLRP spec, section 17.2.3). Index = TV type.
   */
  static final int[] TV_LEN = {0, 2, 8, 8, 8, 8, 1, 2, 2, 4, 2, 2, 2, 12, 2, 2, 4};

  // Status codes
  public static final int M_SUCCESS = 0;
  public static final int M_FIELD_ERROR = 101;
  public static final int M_UNSUPPORTED_MESSAGE = 108;

  public record Message(int type, int id, byte[] body) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Message(int otherType, int otherId, byte[] otherBody)
        && type == otherType && id == otherId && Arrays.equals(body, otherBody);
    }

    @Override
    public int hashCode() {
      return 31 * (31 * Integer.hashCode(type) + Integer.hashCode(id)) + Arrays.hashCode(body);
    }

    @Override
    public @NonNull String toString() {
      return "Message[type=" + type + ", id=" + id + ", body=" + Arrays.toString(body) + "]";
    }
  }

  public static void write(OutputStream out, Message m) throws IOException {
    ByteBuffer b = ByteBuffer.allocate(HEADER_LEN + m.body().length);
    b.putShort((short) ((VERSION << 10) | m.type()));
    b.putInt(HEADER_LEN + m.body().length);
    b.putInt(m.id());
    b.put(m.body());
    out.write(b.array());
    out.flush();
  }

  public static Message read(DataInputStream in) throws IOException {
    int first = in.readUnsignedShort();
    int version = (first >> 10) & 0x7;
    if (version != VERSION) {
      throw new IOException("Unsupported LLRP version " + version);
    }
    long len = in.readInt() & 0xFFFFFFFFL;
    if (len < HEADER_LEN || len > MAX_MESSAGE_LEN) {
      throw new IOException("Invalid LLRP message length " + len);
    }
    int id = in.readInt();
    byte[] body = new byte[(int) len - HEADER_LEN];
    in.readFully(body);
    return new Message(first & 0x3FF, id, body);
  }

  public static byte[] encode(Message m) {
    var out = new ByteArrayOutputStream();
    try {
      write(out, m);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return out.toByteArray();
  }

  /**
   * Tiny big-endian builder for parameter bodies.
   */
  public static final class Bytes {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public Bytes u8(int v) {
      out.write(v);
      return this;
    }

    public Bytes u16(int v) {
      u8(v >> 8);
      return u8(v);
    }

    public Bytes u32(long v) {
      u16((int) (v >> 16));
      return u16((int) v);
    }

    public Bytes u64(long v) {
      u32(v >>> 32);
      return u32(v);
    }

    public Bytes raw(byte[] v) {
      out.writeBytes(v);
      return this;
    }

    public byte[] toBytes() {
      return out.toByteArray();
    }
  }

  /**
   * TLV parameter: 6 reserved bits + 10-bit type, u16 total length, value.
   */
  public static byte[] tlv(int type, byte[]... parts) {
    var body = new Bytes();
    for (byte[] p : parts) {
      body.raw(p);
    }
    byte[] v = body.toBytes();
    return new Bytes().u16(type & 0x3FF).u16(4 + v.length).raw(v).toBytes();
  }

  /**
   * TV parameter: 1 bit set + 7-bit type, then the value (fixed length per type).
   */
  public static byte[] tv(int type, byte[] value) {
    return new Bytes().u8(0x80 | type).raw(value).toBytes();
  }

  public static byte[] llrpStatus(int code, String description) {
    byte[] d = description.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    return tlv(P_LLRP_STATUS, new Bytes().u16(code).u16(d.length).raw(d).toBytes());
  }

  /**
   * Reads the LLRPStatus code from a response body (first parameter by spec).
   */
  public static int statusCode(byte[] body) {
    ByteBuffer b = ByteBuffer.wrap(body);
    while (b.remaining() >= 4) {
      int type = b.getShort() & 0x3FF;
      int len = b.getShort() & 0xFFFF;
      if (type == P_LLRP_STATUS) {
        return b.getShort() & 0xFFFF;
      }
      b.position(b.position() + len - 4);
    }
    throw new IllegalArgumentException("No LLRPStatus parameter in body");
  }

  /**
   * Reads the LLRPStatus description (maybe empty) from a response body.
   */
  public static String statusDescription(byte[] body) {
    ByteBuffer b = ByteBuffer.wrap(body);
    while (b.remaining() >= 4) {
      int type = b.getShort() & 0x3FF;
      int len = b.getShort() & 0xFFFF;
      if (type == P_LLRP_STATUS) {
        b.getShort(); // status code
        int textLen = b.getShort() & 0xFFFF;
        byte[] text = new byte[Math.min(textLen, b.remaining())];
        b.get(text);
        return new String(text, java.nio.charset.StandardCharsets.UTF_8);
      }
      b.position(b.position() + len - 4);
    }
    return "";
  }

  /**
   * Body of START/STOP/ENABLE/DISABLE/DELETE_ROSPEC: only the ROSpecID.
   */
  public static byte[] roSpecIdBody(long roSpecId) {
    return new Bytes().u32(roSpecId).toBytes();
  }

  public static long readU32(byte[] body, int offset) {
    return ByteBuffer.wrap(body, offset, 4).getInt() & 0xFFFFFFFFL;
  }
}
