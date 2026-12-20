package dev.jpje.rfidmqtt.education;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.TagRead;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class EducationControllerTest {

  private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new EducationController()).build();
  private final EpcEducationService epc = new EpcEducationService();
  private final LlrpEducationService llrp = new LlrpEducationService();

  @Test
  void explainsTheGs1ExampleAndRejectsBadHex() throws Exception {
    mvc.perform(get("/api/education/epc/3074257BF7194E4000001A85"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sgtin96").value(true))
        .andExpect(jsonPath("$.tagUri").value("urn:epc:tag:sgtin-96:3.0614141.812345.6789"))
        .andExpect(jsonPath("$.segments.length()").value(6))
        .andExpect(jsonPath("$.segments[0].name").value("Header"));

    final var notSgtin = epc.explain("E2801160600002054CC7A1B1");
    assertThat(notSgtin.sgtin96()).isFalse();
    assertThat(notSgtin.error()).contains("Not an SGTIN-96");
    assertThat(notSgtin.segments()).isEmpty();

    mvc.perform(get("/api/education/epc/1234"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").exists());
  }

  @Test
  void decodesLlrpHeaderAndNestedParameters() throws Exception {
    mvc.perform(get("/api/education/llrp/04160000000E0000002A00000001"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(1))
        .andExpect(jsonPath("$.messageType").value(Llrp.START_ROSPEC))
        .andExpect(jsonPath("$.messageName").value("START_ROSPEC"))
        .andExpect(jsonPath("$.messageId").value(42))
        .andExpect(jsonPath("$.lengthValid").value(true))
        .andExpect(jsonPath("$.parameters[0].name").value("ROSpecID"))
        .andExpect(jsonPath("$.parameters[0].summary").value("1"));

    final var read = new TagRead("3074257BF7194E4000001A85", 3, -52, 1_700_000_000_000_000L, 4);
    final byte[] report = Llrp.encode(new Llrp.Message(Llrp.RO_ACCESS_REPORT, 5,
        LlrpMessages.roAccessReport(1, List.of(read))));
    final var explanation = llrp.explain(HexFormat.of().formatHex(report));
    assertThat(explanation.messageName()).isEqualTo("RO_ACCESS_REPORT");
    assertThat(explanation.parameters()).hasSize(1);
    assertThat(explanation.parameters().getFirst().children())
        .extracting(LlrpEducationService.Parameter::name)
        .contains("EPC-96", "AntennaID", "PeakRSSI", "TagSeenCount", "ROSpecID");

    final byte[] addRoSpec = Llrp.encode(new Llrp.Message(Llrp.ADD_ROSPEC, 1, LlrpMessages.addRoSpecBody(7)));
    final var add = llrp.explain(HexFormat.of().formatHex(addRoSpec));
    assertThat(add.parameters().getFirst().summary()).contains("ROSpecID = 7");
    assertThat(add.parameters().getFirst().children())
        .extracting(LlrpEducationService.Parameter::name)
        .contains("ROBoundarySpec", "AISpec", "ROReportSpec");

    final byte[] disable = Llrp.encode(new Llrp.Message(Llrp.DISABLE_ROSPEC, 8, Llrp.roSpecIdBody(7)));
    assertThat(llrp.explain(HexFormat.of().formatHex(disable)).messageName())
        .isEqualTo("DISABLE_ROSPEC");
  }

  @Test
  void exposesLlrpSchemaWithMessagesRoSchemaAndStateMachine() throws Exception {
    final var schema = new LlrpSchemaService().schema();
    assertThat(schema.protocol()).isEqualTo("LLRP 1.0.1");
    assertThat(schema.header()).hasSize(5);
    assertThat(schema.messages()).extracting(LlrpSchemaService.MessageSpec::name)
        .contains("ADD_ROSPEC", "DELETE_ROSPEC", "START_ROSPEC", "STOP_ROSPEC",
            "ENABLE_ROSPEC", "DISABLE_ROSPEC", "DISABLE_ROSPEC_RESPONSE", "RO_ACCESS_REPORT");
    assertThat(schema.parameters().getFirst().name()).isEqualTo("ROSpec");
    assertThat(schema.parameters().getFirst().children())
        .extracting(LlrpSchemaService.ParamSpec::name)
        .containsExactly("ROBoundarySpec", "AISpec", "ROReportSpec");
    assertThat(schema.roSpecStateMachine().initialState()).isEqualTo("DISABLED");
    assertThat(schema.roSpecStateMachine().transitions()).hasSize(4);
    assertThat(schema.roSpecStateMachine().legalCommands())
        .containsEntry("INACTIVE", List.of("DISABLE_ROSPEC", "START_ROSPEC"));
    assertThat(schema.reportTvFields()).extracting(LlrpSchemaService.TvSpec::name)
        .contains("EPC-96", "ROSpecID", "TagSeenCount");
    assertThat(schema.lifecycle()).containsSubsequence("ADD_ROSPEC", "ENABLE_ROSPEC",
        "START_ROSPEC", "STOP_ROSPEC", "DISABLE_ROSPEC");

    mvc.perform(get("/api/education/llrp/schema"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.protocol").value("LLRP 1.0.1"))
        .andExpect(jsonPath("$.parameters[0].name").value("ROSpec"))
        .andExpect(jsonPath("$.roSpecStateMachine.transitions.length()").value(4));
  }

  @Test
  void buildsTheCompleteRoSpecLifecycleWithExactFrames() throws Exception {
    final var plan = new RoSpecLabService().plan(7);
    assertThat(plan.roSpecId()).isEqualTo(7);
    assertThat(plan.frames()).extracting(RoSpecLabService.Frame::messageName)
        .containsExactly("DELETE_ROSPEC", "ADD_ROSPEC", "ENABLE_ROSPEC", "START_ROSPEC",
            "STOP_ROSPEC", "DISABLE_ROSPEC", "DELETE_ROSPEC");
    assertThat(plan.frames()).extracting(RoSpecLabService.Frame::expectedState)
        .containsExactly("—", "DISABLED", "INACTIVE", "ACTIVE", "INACTIVE", "DISABLED", "—");
    final var add = plan.frames().get(1);
    assertThat(add.hex()).isEqualTo(HexFormat.of().withUpperCase().formatHex(
        Llrp.encode(new Llrp.Message(Llrp.ADD_ROSPEC, 2, LlrpMessages.addRoSpecBody(7)))));
    final var decoded = llrp.explain(add.hex());
    assertThat(decoded.parameters().getFirst().summary()).contains("ROSpecID = 7");
    assertThat(decoded.parameters().getFirst().children())
        .extracting(LlrpEducationService.Parameter::name)
        .containsExactly("ROBoundarySpec", "AISpec", "ROReportSpec");
    final var disable = llrp.explain(plan.frames().get(5).hex());
    assertThat(disable.messageName()).isEqualTo("DISABLE_ROSPEC");
    assertThat(disable.parameters().getFirst().summary()).isEqualTo("7");
    assertThat(plan.stateMachine().transitions()).hasSize(4);

    mvc.perform(get("/api/education/llrp/rospec").param("roSpecId", "7"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.roSpecId").value(7))
        .andExpect(jsonPath("$.frames.length()").value(7))
        .andExpect(jsonPath("$.frames[1].messageName").value("ADD_ROSPEC"))
        .andExpect(jsonPath("$.addRoSpecHex").value(add.hex()));

    mvc.perform(get("/api/education/llrp/rospec").param("roSpecId", "0"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").exists());
  }

  @Test
  void reportsLengthVersionAndHexErrors() throws Exception {
    final var mismatch = llrp.explain("04160001000E0000002A00000001");
    assertThat(mismatch.lengthValid()).isFalse();
    assertThat(mismatch.warnings()).anyMatch(warning -> warning.contains("no coincide"));

    final var wrongVersion = llrp.explain("00160000000E0000002A00000001");
    assertThat(wrongVersion.versionValid()).isFalse();
    assertThat(wrongVersion.warnings()).anyMatch(warning -> warning.contains("Versión"));

    mvc.perform(get("/api/education/llrp/zz"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/education/llrp/0416"))
        .andExpect(status().isBadRequest());
  }
}
