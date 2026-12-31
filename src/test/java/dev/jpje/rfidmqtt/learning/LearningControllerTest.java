package dev.jpje.rfidmqtt.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HexFormat;
import java.util.List;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class LearningControllerTest {

  private static final String SGTIN_HEX = "3074257BF7194E4000001A85";
  private static final String SGTIN_URI = "urn:epc:tag:sgtin-96:3.0614141.812345.6789";
  private static final String NON_SGTIN_HEX = "E2801160600002054CC7A1B1";
  private static final String START_ROSPEC_HEX = "0C160000000E0000002A00000001";
  private static final String ENDPOINT_EPC = "/api/learning/epc/";
  private static final String ENDPOINT_LLRP = "/api/learning/llrp/";
  private static final String ENDPOINT_ROSPEC = "/api/learning/llrp/rospec";
  private static final int ROSPEC_ID = 7;
  private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LearningController()).build();
  private final EpcLearningService epc = new EpcLearningService();
  private final LlrpLearningService llrp = new LlrpLearningService();

  @Test
  void explainsSgtinExample() throws Exception {
    mvc.perform(get(ENDPOINT_EPC + SGTIN_HEX))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.sgtin96").value(true))
      .andExpect(jsonPath("$.tagUri").value(SGTIN_URI))
      .andExpect(jsonPath("$.segments.length()").value(6))
      .andExpect(jsonPath("$.segments[0].name").value("Header"));
  }

  @Test
  void reportsNonSgtinEpc() {
    final var notSgtin = epc.explain(NON_SGTIN_HEX);

    assertThat(notSgtin.sgtin96()).as("SGTIN flag").isFalse();
    assertThat(notSgtin.error()).as("error message").contains("Not an SGTIN-96");
    assertThat(notSgtin.segments()).as("segments for non-SGTIN").isEmpty();
  }

  @Test
  void rejectsMalformedEpcHex() throws Exception {
    mvc.perform(get(ENDPOINT_EPC + "1234"))
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.error").exists());
  }

  @Test
  void decodesStartRoSpecFrame() throws Exception {
    mvc.perform(get(ENDPOINT_LLRP + START_ROSPEC_HEX))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.version").value(3))
      .andExpect(jsonPath("$.messageType").value(Llrp.START_ROSPEC))
      .andExpect(jsonPath("$.messageName").value("START_ROSPEC"))
      .andExpect(jsonPath("$.messageId").value(42))
      .andExpect(jsonPath("$.lengthValid").value(true))
      .andExpect(jsonPath("$.parameters[0].name").value("ROSpecID"))
      .andExpect(jsonPath("$.parameters[0].summary").value("1"));
  }

  @Test
  void decodesRoAccessReport() {
    final var read = new TagRead(SGTIN_HEX, 3, -52, 1_700_000_000_000_000L, 4);
    final byte[] report = Llrp.encode(new Llrp.Message(Llrp.RO_ACCESS_REPORT, 5,
      LlrpMessages.roAccessReport(1, List.of(read))));
    final var explanation = llrp.explain(HexFormat.of().formatHex(report));

    assertThat(explanation.messageName()).as("message name").isEqualTo("RO_ACCESS_REPORT");
    assertThat(explanation.parameters()).as("report parameters").hasSize(1);
    assertThat(explanation.parameters().getFirst().children())
      .as("TagReportData children")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("EPC-96", "AntennaID", "PeakRSSI", "TagSeenCount", "ROSpecID");
  }

  @Test
  void decodesAddRoSpec() {
    final byte[] addRoSpec = Llrp.encode(new Llrp.Message(Llrp.ADD_ROSPEC, 1, LlrpMessages.addRoSpecBody(ROSPEC_ID)));
    final var add = llrp.explain(HexFormat.of().formatHex(addRoSpec));

    assertThat(add.parameters().getFirst().summary()).as("ROSpec summary").contains("ROSpecID = 7");
    assertThat(add.parameters().getFirst().children())
      .as("ROSpec children")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("ROBoundarySpec", "AISpec", "ROReportSpec");
  }

  @Test
  void decodesSetReaderConfig() {
    final byte[] config = Llrp.encode(new Llrp.Message(Llrp.SET_READER_CONFIG, 2,
      LlrpMessages.setReaderConfigBody(1, 12)));
    final var configExplanation = llrp.explain(HexFormat.of().formatHex(config));

    assertThat(configExplanation.messageName()).as("message name").isEqualTo("SET_READER_CONFIG");
    assertThat(configExplanation.parameters())
      .as("SET_READER_CONFIG parameters")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("ResetToFactoryDefault", "AntennaConfiguration");
    assertThat(configExplanation.parameters().get(1).children())
      .as("AntennaConfiguration children")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("RFTransmitter");
  }

  @Test
  void decodesFilteredAddRoSpec() {
    final byte[] filtered = Llrp.encode(new Llrp.Message(Llrp.ADD_ROSPEC, 3,
      LlrpMessages.addRoSpecBody(ROSPEC_ID, "E280")));
    final var filteredExplanation = llrp.explain(HexFormat.of().formatHex(filtered));

    assertThat(filteredExplanation.parameters().getFirst().children())
      .as("ROSpec children")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("AISpec");
    final var aiSpec = filteredExplanation.parameters().getFirst().children().get(1);
    final var inventory = aiSpec.children().get(1);
    assertThat(inventory.children())
      .as("InventoryParameterSpec children")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("AntennaConfiguration");
    assertThat(inventory.children().getFirst().children().getFirst().children().getFirst().children())
      .as("C1G2 filter children")
      .extracting(LlrpLearningService.Parameter::name)
      .contains("C1G2TagInventoryMask", "C1G2TagInventoryStateUnawareFilterAction");
  }

  @Test
  void decodesDisableRoSpec() {
    final byte[] disable = Llrp.encode(new Llrp.Message(Llrp.DISABLE_ROSPEC, 8, Llrp.roSpecIdBody(ROSPEC_ID)));
    final var explanation = llrp.explain(HexFormat.of().formatHex(disable));

    assertThat(explanation.messageName()).as("message name").isEqualTo("DISABLE_ROSPEC");
    assertThat(explanation.parameters().getFirst().summary()).as("ROSpecID summary").isEqualTo("7");
  }

  @Test
  void decodesVersionNegotiationMessages() {
    final byte[] setProtocol = Llrp.encode(new Llrp.Message(Llrp.NEGOTIATION_VERSION,
      Llrp.SET_PROTOCOL_VERSION, 9, LlrpMessages.protocolVersionBody(3)));
    final var setExplanation = llrp.explain(HexFormat.of().formatHex(setProtocol));
    assertThat(setExplanation.messageName()).as("set protocol message").isEqualTo("SET_PROTOCOL_VERSION");
    assertThat(setExplanation.parameters().getFirst().name()).as("protocol parameter name")
      .isEqualTo("ProtocolVersion");
    assertThat(setExplanation.parameters().getFirst().summary()).as("protocol version value").isEqualTo("3");

    final byte[] versionResponse = Llrp.encode(new Llrp.Message(Llrp.NEGOTIATION_VERSION,
      Llrp.GET_SUPPORTED_VERSION_RESPONSE, 10, LlrpMessages.getSupportedVersionResponse(1, 3)));
    final var responseExplanation = llrp.explain(HexFormat.of().formatHex(versionResponse));
    assertThat(responseExplanation.parameters())
      .as("supported version response parameters")
      .extracting(LlrpLearningService.Parameter::name)
      .containsExactly("CurrentVersion", "SupportedVersion", "LLRPStatus");
  }

  @Test
  void buildsLlrpSchema() {
    final var schema = new LlrpSchemaService().schema();

    assertThat(schema.protocol()).as("protocol").isEqualTo("LLRP 2.0");
    assertThat(schema.header()).as("header fields").hasSize(5);
    assertThat(schema.messages()).as("message catalog")
      .extracting(LlrpSchemaService.MessageSpec::name)
      .contains("GET_SUPPORTED_VERSION", "SET_PROTOCOL_VERSION", "SET_READER_CONFIG",
        "ADD_ROSPEC", "DELETE_ROSPEC", "START_ROSPEC", "STOP_ROSPEC", "ENABLE_ROSPEC",
        "DISABLE_ROSPEC", "DISABLE_ROSPEC_RESPONSE", "RO_ACCESS_REPORT");
    assertThat(schema.parameters().getFirst().name()).as("ROSpec parameter name").isEqualTo("ROSpec");
    assertThat(schema.parameters().getFirst().children())
      .as("ROSpec children")
      .extracting(LlrpSchemaService.ParamSpec::name)
      .containsExactly("ROBoundarySpec", "AISpec", "ROReportSpec");
    assertThat(schema.roSpecStateMachine().initialState()).as("initial state").isEqualTo("DISABLED");
    assertThat(schema.roSpecStateMachine().transitions()).as("transition count").hasSize(4);
    assertThat(schema.roSpecStateMachine().legalCommands()).as("INACTIVE commands")
      .containsEntry("INACTIVE", List.of("DISABLE_ROSPEC", "START_ROSPEC"));
    assertThat(schema.reportTvFields()).as("report TV fields")
      .extracting(LlrpSchemaService.TvSpec::name)
      .contains("EPC-96", "ROSpecID", "TagSeenCount");
    assertThat(schema.lifecycle()).as("ROSpec lifecycle")
      .containsSubsequence("ADD_ROSPEC", "ENABLE_ROSPEC", "START_ROSPEC", "STOP_ROSPEC", "DISABLE_ROSPEC");
  }

  @Test
  void servesLlrpSchemaEndpoint() throws Exception {
    mvc.perform(get(ENDPOINT_LLRP + "schema"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.protocol").value("LLRP 2.0"))
      .andExpect(jsonPath("$.parameters[0].name").value("ROSpec"))
      .andExpect(jsonPath("$.roSpecStateMachine.transitions.length()").value(4))
      .andExpect(header().stringValues(HttpHeaders.CACHE_CONTROL, "public, max-age=3600"));
  }

  @Test
  void buildsCompleteRoSpecPlan() {
    final var plan = new RoSpecLabService().plan(ROSPEC_ID);

    assertThat(plan.roSpecId()).as("ROSpec id").isEqualTo(ROSPEC_ID);
    assertThat(plan.frames()).as("lifecycle message names")
      .extracting(RoSpecLabService.Frame::messageName)
      .containsExactly("DELETE_ROSPEC", "ADD_ROSPEC", "ENABLE_ROSPEC", "START_ROSPEC",
        "STOP_ROSPEC", "DISABLE_ROSPEC", "DELETE_ROSPEC");
    assertThat(plan.frames()).as("expected states")
      .extracting(RoSpecLabService.Frame::expectedState)
      .containsExactly("—", "DISABLED", "INACTIVE", "ACTIVE", "INACTIVE", "DISABLED", "—");
    final var add = plan.frames().get(1);
    assertThat(add.hex()).as("ADD_ROSPEC frame")
      .isEqualTo(HexFormat.of().withUpperCase().formatHex(
        Llrp.encode(new Llrp.Message(Llrp.ADD_ROSPEC, 2, LlrpMessages.addRoSpecBody(ROSPEC_ID)))));
    final var decoded = llrp.explain(add.hex());
    assertThat(decoded.parameters().getFirst().summary()).as("decoded ADD_ROSPEC").contains("ROSpecID = 7");
    assertThat(decoded.parameters().getFirst().children())
      .as("decoded ADD_ROSPEC children")
      .extracting(LlrpLearningService.Parameter::name)
      .containsExactly("ROBoundarySpec", "AISpec", "ROReportSpec");
    final var disable = llrp.explain(plan.frames().get(5).hex());
    assertThat(disable.messageName()).as("decoded DISABLE_ROSPEC").isEqualTo("DISABLE_ROSPEC");
    assertThat(disable.parameters().getFirst().summary()).as("decoded DISABLE_ROSPEC id").isEqualTo("7");
    assertThat(plan.stateMachine().transitions()).as("plan transitions").hasSize(4);
  }

  @Test
  void servesRoSpecPlanEndpoint() throws Exception {
    final var plan = new RoSpecLabService().plan(ROSPEC_ID);
    mvc.perform(get(ENDPOINT_ROSPEC).param("roSpecId", String.valueOf(ROSPEC_ID)))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.roSpecId").value(ROSPEC_ID))
      .andExpect(jsonPath("$.frames.length()").value(7))
      .andExpect(jsonPath("$.frames[1].messageName").value("ADD_ROSPEC"))
      .andExpect(jsonPath("$.addRoSpecHex").value(plan.frames().get(1).hex()));
  }

  @Test
  void rejectsInvalidRoSpecId() throws Exception {
    mvc.perform(get(ENDPOINT_ROSPEC).param("roSpecId", "0"))
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.error").exists());
  }

  @Test
  void reportsLengthMismatch() {
    final var mismatch = llrp.explain("0C160001000E0000002A00000001");

    assertThat(mismatch.lengthValid()).as("length valid flag").isFalse();
    assertThat(mismatch.warnings()).as("length warning").anyMatch(warning -> warning.contains("no coincide"));
  }

  @Test
  void reportsUnsupportedVersion() {
    final var wrongVersion = llrp.explain("00160000000E0000002A00000001");

    assertThat(wrongVersion.versionValid()).as("version valid flag").isFalse();
    assertThat(wrongVersion.warnings()).as("version warning").anyMatch(warning -> warning.contains("Versión"));
  }

  @Test
  void reportsNegotiationVersionOnNormalMessage() {
    final var invalidNormalVersion = llrp.explain("08160000000E0000002A00000001");

    assertThat(invalidNormalVersion.versionValid()).as("version valid flag").isFalse();
    assertThat(invalidNormalVersion.warnings()).as("version warning")
      .anyMatch(warning -> warning.contains("Versión"));
  }

  @Test
  void rejectsMalformedLlrpHex() throws Exception {
    mvc.perform(get(ENDPOINT_LLRP + "zz"))
      .andExpect(status().isBadRequest());
    mvc.perform(get(ENDPOINT_LLRP + "0416"))
      .andExpect(status().isBadRequest());
  }
}
