package dev.jpje.rfidmqtt;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Arranca el contexto Spring real (sin lectores ni broker) y verifica estáticos + API didáctica. */
@SpringBootTest(properties = {
  "lab.readers[0].enabled=false",
  "lab.readers[1].enabled=false",
})
class ApplicationSmokeTest {

  @Autowired
  private WebApplicationContext context;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @Test
  void servesPanelAndLearningPages() throws Exception {
    mvc.perform(get("/"))
        .andExpect(status().isOk());

    mvc.perform(get("/index.html"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("Ruta guiada")))
        .andExpect(content().string(containsString("Ruta interactiva")))
        .andExpect(content().string(containsString("Lecturas por EPC")));

    mvc.perform(get("/learn/index.html"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("Ruta interactiva")));
  }

  @Test
  void servesLearningEpcApi() throws Exception {
    mvc.perform(get("/api/learning/epc/3074257BF7194E4000001A85"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tagUri").value("urn:epc:tag:sgtin-96:3.0614141.812345.6789"));
  }

  @Test
  void servesLabConfigApi() throws Exception {
    mvc.perform(get("/api/lab/config"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.topicRoot").value("rfid"))
        .andExpect(jsonPath("$.learningUrl").value("/learn/index.html"));
  }
}
