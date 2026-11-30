package com.example.rfidmqtt.reader;

import static com.example.rfidmqtt.llrp.Llrp.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.rfidmqtt.llrp.Llrp;
import com.example.rfidmqtt.llrp.LlrpMessages;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.Socket;
import org.junit.jupiter.api.Test;

/** The 9 (state, command) combinations of the LLRP ROSpec state machine, over a real socket. */
class RoSpecStateMachineTest {

  private static final int ID = 1;

  @Test
  void onlyTheThreeLegalTransitionsAreAccepted() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, 500, 0)) {
      reader.start();
      try (var socket = new Socket("localhost", reader.getPort())) {
        socket.setSoTimeout(3000);
        OutputStream out = socket.getOutputStream();
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        Llrp.read(in); // READER_EVENT_NOTIFICATION

        assertThat(send(out, in, ADD_ROSPEC, LlrpMessages.addRoSpecBody(ID))).isEqualTo(M_SUCCESS);

        // DISABLED: solo ENABLE
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(ID))).as("START desde DISABLED")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP desde DISABLED")
            .isEqualTo(M_FIELD_ERROR);
        assertThat(send(out, in, ENABLE_ROSPEC, Llrp.roSpecIdBody(ID))).as("ENABLE desde DISABLED")
            .isEqualTo(M_SUCCESS);

        // INACTIVE: solo START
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
        assertThat(send(out, in, STOP_ROSPEC, Llrp.roSpecIdBody(ID))).as("STOP desde ACTIVE")
            .isEqualTo(M_SUCCESS);

        // y un id que no existe nunca es válido
        assertThat(send(out, in, START_ROSPEC, Llrp.roSpecIdBody(99))).as("ROSpec desconocida")
            .isEqualTo(M_FIELD_ERROR);
      }
    }
  }

  private static int send(OutputStream out, DataInputStream in, int type, byte[] body) throws Exception {
    Llrp.write(out, new Llrp.Message(type, 7, body));
    return Llrp.statusCode(Llrp.read(in).body());
  }
}