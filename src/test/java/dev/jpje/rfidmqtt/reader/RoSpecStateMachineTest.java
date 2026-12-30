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

  @Test
  void onlyTheFourLegalTransitionsAreAccepted() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, 500, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(3000);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        Llrp.read(in); // READER_EVENT_NOTIFICATION

        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).isEqualTo(M_SUCCESS);

        // DISABLED: solo ENABLE
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START desde DISABLED")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP desde DISABLED")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, DISABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DISABLE desde DISABLED")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE desde DISABLED")
            .isEqualTo(M_SUCCESS);

        // INACTIVE: solo START y DISABLE
        assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE desde INACTIVE")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP desde INACTIVE")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START desde INACTIVE")
            .isEqualTo(M_SUCCESS);

        // ACTIVE: solo STOP
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START desde ACTIVE")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE desde ACTIVE")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, DISABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DISABLE desde ACTIVE")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP desde ACTIVE")
            .isEqualTo(M_SUCCESS);

        // INACTIVE tras STOP: DISABLE vuelve a DISABLED y se puede re-habilitar
        assertThat(send(out, in, DISABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("DISABLE desde INACTIVE")
            .isEqualTo(M_SUCCESS);
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START tras DISABLE")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("re-ENABLE tras DISABLE")
            .isEqualTo(M_SUCCESS);

        // un id que no existe nunca es válido
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(99))).as("ROSpec desconocida")
            .isEqualTo(M_FIELD_ERROR);
      }
    }
  }

  @Test
  void deleteDuplicateUnsupportedAndCloseAreHandled() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, 500, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(3000);
        final OutputStream out = socket.getOutputStream();
        final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        Llrp.read(in); // READER_EVENT_NOTIFICATION

        assertThat(send(out, in, DELETE_ROSPEC, Llrp.roSpecIdBody(0))).isEqualTo(M_SUCCESS);
        assertThat(send(out, in, ADD_ROSPEC, new byte[4])).as("ROSpec malformada")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).isEqualTo(M_SUCCESS);
        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, DELETE_ROSPEC, Llrp.roSpecIdBody(42))).isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, 1234, new byte[0])).isEqualTo(M_UNSUPPORTED_MESSAGE);

        Llrp.write(out, new Llrp.Message(CLOSE_CONNECTION, 9, new byte[0]));
        final var response = Llrp.read(in);
        assertThat(response.type()).isEqualTo(CLOSE_CONNECTION_RESPONSE);
        assertThat(Llrp.statusCode(response.body())).isEqualTo(M_SUCCESS);
      }
    }
  }

  private static int send(final OutputStream out, final DataInputStream in, final int type, final byte[] body) throws Exception {
    Llrp.write(out, new Llrp.Message(type, 7, body));
    return Llrp.statusCode(Llrp.read(in).body());
  }
}
