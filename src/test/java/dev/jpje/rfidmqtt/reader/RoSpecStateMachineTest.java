package dev.jpje.rfidmqtt.reader;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.Socket;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import org.junit.jupiter.api.Test;

/** The 12 (state, command) combinations of the LLRP ROSpec state machine, over a real socket. */
class RoSpecStateMachineTest {

  private static final int ID = 1;
  private static final int SOCKET_TIMEOUT_MS = 3000;
  private static final int READER_ANTENNAS = 2;
  private static final int REPORT_PERIOD_MS = 500;
  private static final int APPLIED_POWER_DBM = 12;
  private static final int DEFAULT_POWER_DBM = 27;
  private static final int INVALID_ANTENNA = 3;
  private static final int UNKNOWN_ROSPEC_ID = 99;
  private static final int UNKNOWN_MESSAGE_TYPE = 1234;

  @Test
  void onlyTheFourLegalTransitionsAreAccepted() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);
        negotiate(out, in);

        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).as("ADD_ROSPEC")
            .isEqualTo(M_SUCCESS);
        assertDisabledStateOnlyAcceptsEnable(out, in);
        assertInactiveStateAcceptsStartAndDisable(out, in);
        assertActiveStateOnlyAcceptsStop(out, in);
        assertInactiveAfterStopCanBeDisabledAndReenabled(out, in);
        assertUnknownRoSpecIdIsRejected(out, in);
      }
    }
  }

  @Test
  void deleteDuplicateAndUnsupportedMessagesAreHandled() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);
        negotiate(out, in);

        assertThat(send(out, in, DELETE_ROSPEC, Llrp.roSpecIdBody(0))).as("DELETE_ROSPEC all")
            .isEqualTo(M_SUCCESS);
        assertThat(send(out, in, ADD_ROSPEC, new byte[4])).as("malformed ROSpec")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).as("first ADD_ROSPEC")
            .isEqualTo(M_SUCCESS);
        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).as("duplicate ADD_ROSPEC")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, DELETE_ROSPEC, Llrp.roSpecIdBody(42))).as("unknown ROSpec delete")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, UNKNOWN_MESSAGE_TYPE, new byte[0])).as("unsupported message")
            .isEqualTo(M_UNSUPPORTED_MESSAGE);
      }
    }
  }

  @Test
  void closeConnectionIsAcknowledged() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);
        negotiate(out, in);

        Llrp.write(out, new Llrp.Message(CLOSE_CONNECTION, 9, new byte[0]));
        final var response = Llrp.read(in);
        assertThat(response.type()).as("close connection response type").isEqualTo(CLOSE_CONNECTION_RESPONSE);
        assertThat(Llrp.statusCode(response.body())).as("close connection status").isEqualTo(M_SUCCESS);
      }
    }
  }

  @Test
  void setReaderConfigAppliesPowerAndRejectsInvalidAntennas() throws Exception {
    try (var reader = new VirtualLlrpReader(0, READER_ANTENNAS, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);
        negotiate(out, in);

        assertThat(send(out, in, SET_READER_CONFIG, LlrpMessages.setReaderConfigBody(1, APPLIED_POWER_DBM)))
            .as("SET_READER_CONFIG for antenna 1").isEqualTo(M_SUCCESS);
        assertThat(reader.power(1)).as("applied power").isEqualTo(APPLIED_POWER_DBM);
        assertThat(reader.power(2)).as("default power").isEqualTo(DEFAULT_POWER_DBM);
        assertThat(send(out, in, SET_READER_CONFIG,
            LlrpMessages.setReaderConfigBody(INVALID_ANTENNA, APPLIED_POWER_DBM)))
            .as("SET_READER_CONFIG for unknown antenna").isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, SET_READER_CONFIG, new byte[0])).as("empty SET_READER_CONFIG")
            .isEqualTo(M_FIELD_ERROR);
      }
    }
  }

  @Test
  void addRoSpecAppliesFilterAndDeleteClearsIt() throws Exception {
    try (var reader = new VirtualLlrpReader(0, READER_ANTENNAS, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);
        negotiate(out, in);

        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID, "e280")))
            .as("ADD_ROSPEC with filter").isEqualTo(M_SUCCESS);
        assertThat(reader.config()).as("filter applied to reader").containsEntry("filter", "E280");
        assertThat(send(out, in, DELETE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DELETE_ROSPEC")
            .isEqualTo(M_SUCCESS);
        assertThat(reader.config()).as("filter cleared on delete").containsEntry("filter", "");
      }
    }
  }

  @Test
  void rejectsNormalMessageBeforeVersionNegotiation() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        final var greeting = Llrp.read(in);
        assertThat(greeting.version()).as("initial greeting version").isEqualTo(INITIAL_VERSION);

        // Antes de negociar no se aceptan mensajes normales con la versión de negociación.
        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, START_ROSPEC, 10, Llrp.roSpecIdBody(1)));
        final var before = Llrp.read(in);
        assertThat(before.type()).as("normal message before negotiation").isEqualTo(ERROR_MESSAGE);
        assertThat(before.version()).as("error version").isEqualTo(NEGOTIATION_VERSION);
        assertThat(Llrp.statusCode(before.body())).as("error status").isEqualTo(M_UNSUPPORTED_VERSION);
      }
    }
  }

  @Test
  void negotiatesSupportedVersionAndRejectsWrongOrRepeatedSelection() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);

        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, GET_SUPPORTED_VERSION, 11, new byte[0]));
        final var supported = Llrp.read(in);
        assertThat(supported.version()).as("supported version response version").isEqualTo(NEGOTIATION_VERSION);
        assertThat(LlrpMessages.parseGetSupportedVersionResponse(supported.body()))
            .as("supported version info")
            .isEqualTo(new LlrpMessages.VersionInfo(INITIAL_VERSION, VERSION));

        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, SET_PROTOCOL_VERSION, 12,
            LlrpMessages.protocolVersionBody(1)));
        final var legacy = Llrp.read(in);
        assertThat(legacy.type()).as("legacy selection response type").isEqualTo(SET_PROTOCOL_VERSION_RESPONSE);
        assertThat(Llrp.statusCode(legacy.body())).as("legacy selection status").isEqualTo(M_UNSUPPORTED_VERSION);

        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, SET_PROTOCOL_VERSION, 13,
            LlrpMessages.protocolVersionBody(VERSION + 1)));
        final var unsupported = Llrp.read(in);
        assertThat(unsupported.type()).as("unsupported selection response type")
            .isEqualTo(SET_PROTOCOL_VERSION_RESPONSE);
        assertThat(Llrp.statusCode(unsupported.body())).as("unsupported selection status")
            .isEqualTo(M_UNSUPPORTED_VERSION);

        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, SET_PROTOCOL_VERSION, 14,
            LlrpMessages.protocolVersionBody(VERSION)));
        final var selected = Llrp.read(in);
        assertThat(Llrp.statusCode(selected.body())).as("selected protocol status").isEqualTo(M_SUCCESS);

        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, SET_PROTOCOL_VERSION, 15,
            LlrpMessages.protocolVersionBody(VERSION)));
        final var repeated = Llrp.read(in);
        assertThat(Llrp.statusCode(repeated.body())).as("repeated selection status")
            .isEqualTo(M_UNEXPECTED_MESSAGE);
      }
    }
  }

  @Test
  void rejectsNegotiationVersionAfterProtocolSelection() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, REPORT_PERIOD_MS, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(SOCKET_TIMEOUT_MS);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        readGreeting(in);
        negotiate(out, in);

        Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, DELETE_ROSPEC, 16, Llrp.roSpecIdBody(0)));
        final var staleVersion = Llrp.read(in);
        assertThat(staleVersion.type()).as("stale version error type").isEqualTo(ERROR_MESSAGE);
        assertThat(staleVersion.version()).as("stale version error version").isEqualTo(NEGOTIATION_VERSION);
        assertThat(Llrp.statusCode(staleVersion.body())).as("stale version status")
            .isEqualTo(M_UNSUPPORTED_VERSION);
      }
    }
  }

  private static void assertDisabledStateOnlyAcceptsEnable(final OutputStream out, final DataInputStream in)
      throws Exception {
    assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START from DISABLED")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP from DISABLED")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, DISABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DISABLE from DISABLED")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE from DISABLED")
        .isEqualTo(M_SUCCESS);
  }

  private static void assertInactiveStateAcceptsStartAndDisable(final OutputStream out, final DataInputStream in)
      throws Exception {
    assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE from INACTIVE")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP from INACTIVE")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START from INACTIVE")
        .isEqualTo(M_SUCCESS);
  }

  private static void assertActiveStateOnlyAcceptsStop(final OutputStream out, final DataInputStream in)
      throws Exception {
    assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START from ACTIVE")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE from ACTIVE")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, DISABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DISABLE from ACTIVE")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP from ACTIVE")
        .isEqualTo(M_SUCCESS);
  }

  private static void assertInactiveAfterStopCanBeDisabledAndReenabled(final OutputStream out,
      final DataInputStream in) throws Exception {
    assertThat(send(out, in, DISABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DISABLE from INACTIVE")
        .isEqualTo(M_SUCCESS);
    assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START after DISABLE")
        .isEqualTo(M_FIELD_ERROR);
    assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("re-ENABLE after DISABLE")
        .isEqualTo(M_SUCCESS);
  }

  private static void assertUnknownRoSpecIdIsRejected(final OutputStream out, final DataInputStream in)
      throws Exception {
    assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(UNKNOWN_ROSPEC_ID))).as("unknown ROSpec id")
        .isEqualTo(M_FIELD_ERROR);
  }

  private static void readGreeting(final DataInputStream in) throws Exception {
    Llrp.read(in);
  }

  private static void negotiate(final OutputStream out, final DataInputStream in) throws Exception {
    Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, GET_SUPPORTED_VERSION, 1, new byte[0]));
    final var supported = Llrp.read(in);
    assertThat(supported.version()).as("supported response version").isEqualTo(NEGOTIATION_VERSION);
    assertThat(supported.type()).as("supported response type").isEqualTo(GET_SUPPORTED_VERSION_RESPONSE);
    assertThat(Llrp.statusCode(supported.body(), 2)).as("supported response status").isEqualTo(M_SUCCESS);
    final var info = LlrpMessages.parseGetSupportedVersionResponse(supported.body());
    assertThat(info.currentVersion()).as("current version before negotiation").isEqualTo(INITIAL_VERSION);
    assertThat(info.supportedVersion()).as("supported version").isEqualTo(VERSION);

    Llrp.write(out, new Llrp.Message(NEGOTIATION_VERSION, SET_PROTOCOL_VERSION, 2,
        LlrpMessages.protocolVersionBody(VERSION)));
    final var set = Llrp.read(in);
    assertThat(set.version()).as("set protocol response version").isEqualTo(NEGOTIATION_VERSION);
    assertThat(set.type()).as("set protocol response type").isEqualTo(SET_PROTOCOL_VERSION_RESPONSE);
    assertThat(Llrp.statusCode(set.body())).as("set protocol status").isEqualTo(M_SUCCESS);
  }

  private static int send(final OutputStream out, final DataInputStream in, final int type, final byte[] body)
      throws Exception {
    Llrp.write(out, new Llrp.Message(type, 7, body));
    return Llrp.statusCode(Llrp.read(in).body());
  }
}
