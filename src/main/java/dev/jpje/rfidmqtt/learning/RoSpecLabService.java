package dev.jpje.rfidmqtt.learning;

import static dev.jpje.rfidmqtt.llrp.Llrp.ADD_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.DELETE_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.DISABLE_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.ENABLE_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.START_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.STOP_ROSPEC;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;

/**
 * Builds the exact frames of a complete ROSpec lifecycle so a learner can inspect each command
 * on the wire and see which state it expects before sending it to a reader.
 */
public class RoSpecLabService {

  private static final HexFormat HEX = HexFormat.of().withUpperCase();
  private static final long MAX_ROSPEC_ID = 0xFFFFFFFFL;

  public record Frame(String step, int messageType, String messageName, int messageId,
                      String hex, String expectedState, String explanation) {
  }

  public record Plan(long roSpecId, String addRoSpecHex, List<Frame> frames,
                     LlrpSchemaService.StateMachine stateMachine) {

    public Plan {
      frames = frames == null ? List.of() : List.copyOf(frames);
    }
  }

  public Plan plan(final long roSpecId) {
    if (roSpecId <= 0 || roSpecId > MAX_ROSPEC_ID) {
      throw new IllegalArgumentException("roSpecId debe estar entre 1 y 4294967295");
    }
    final var schema = new LlrpSchemaService().schema();
    final Map<Integer, String> messageNames = schema.messages().stream()
        .collect(Collectors.toMap(LlrpSchemaService.MessageSpec::type, LlrpSchemaService.MessageSpec::name));
    final List<Frame> frames = List.of(
        frame(messageNames, "clear", DELETE_ROSPEC, 1, Llrp.roSpecIdBody(0), "—",
            "DELETE_ROSPEC(0) limpia todas las ROSpec previas para partir de un lector conocido"),
        frame(messageNames, "add", ADD_ROSPEC, 2, LlrpMessages.addRoSpecBody(roSpecId), "DISABLED",
            "ADD_ROSPEC añade la ROSpec (ROBoundarySpec + AISpec + ROReportSpec); nace DISABLED"),
        frame(messageNames, "enable", ENABLE_ROSPEC, 3, Llrp.roSpecIdBody(roSpecId), "INACTIVE",
            "ENABLE_ROSPEC valida la ROSpec y la deja INACTIVE, lista para arrancar"),
        frame(messageNames, "start", START_ROSPEC, 4, Llrp.roSpecIdBody(roSpecId), "ACTIVE",
            "START_ROSPEC pasa a ACTIVE: el lector empieza a emitir RO_ACCESS_REPORT"),
        frame(messageNames, "stop", STOP_ROSPEC, 5, Llrp.roSpecIdBody(roSpecId), "INACTIVE",
            "STOP_ROSPEC detiene el inventario y vuelve a INACTIVE"),
        frame(messageNames, "disable", DISABLE_ROSPEC, 6, Llrp.roSpecIdBody(roSpecId), "DISABLED",
            "DISABLE_ROSPEC deshabilita la ROSpec: INACTIVE → DISABLED"),
        frame(messageNames, "remove", DELETE_ROSPEC, 7, Llrp.roSpecIdBody(roSpecId), "—",
            "DELETE_ROSPEC(id) elimina la ROSpec del lector"));
    final String addHex = frames.get(1).hex();
    return new Plan(roSpecId, addHex, frames, schema.roSpecStateMachine());
  }

  private static Frame frame(final Map<Integer, String> messageNames, final String step, final int messageType,
                             final int messageId, final byte[] body, final String expectedState,
                             final String explanation) {
    final byte[] wire = Llrp.encode(new Llrp.Message(messageType, messageId, body));
    final String messageName = messageNames.getOrDefault(messageType, "MESSAGE_" + messageType);
    return new Frame(step, messageType, messageName, messageId, HEX.formatHex(wire), expectedState, explanation);
  }
}
