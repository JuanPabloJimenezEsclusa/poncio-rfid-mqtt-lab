package com.example.rfidmqtt;

import com.example.rfidmqtt.bridge.LlrpClient;
import com.example.rfidmqtt.bridge.MqttGateway;
import com.example.rfidmqtt.reader.VirtualLlrpReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns every reader trio —virtual reader, LLRP client, MQTT gateway— and their lifecycle.
 * One trio per entry of {@code lab.readers}; they share the broker and nothing else.
 */
public class LabRuntime implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(LabRuntime.class);

  private final LabProperties props;
  private final List<VirtualLlrpReader> readers = new ArrayList<>();
  private final List<MqttGateway> gateways = new ArrayList<>();
  private final List<LlrpClient> clients = new ArrayList<>();

  public LabRuntime(LabProperties props) {
    this.props = props;
  }

  public void start() {
    for (LabProperties.Reader r : props.readers()) {
      if (!r.isEnabled()) {
        LOG.info("Reader {} disabled", r.id());
        continue;
      }
      var gateway = new MqttGateway(props.mqtt(), r.id());
      VirtualLlrpReader virtual = null;
      if (r.isVirtual()) {
        virtual = new VirtualLlrpReader(r.port(), r.antennas(), r.reportPeriodMs(), r.initialTags(),
            props.scenarios(), r.scenario());
        try {
          virtual.start();
        } catch (java.net.BindException e) {
          throw new IllegalStateException("Reader " + r.id() + " cannot listen on port " + r.port()
              + ": port already in use. Another instance of the lab is probably running; stop it or"
              + " change lab.readers[" + r.id() + "].port.", e);
        } catch (IOException e) {
          throw new IllegalStateException("Reader " + r.id() + " cannot listen on port " + r.port(), e);
        }
        readers.add(virtual);
      }
      var client = new LlrpClient(r.host(), r.port(), gateway);
      gateway.attach(client, virtual);
      gateway.connect();
      client.start();
      gateways.add(gateway);
      clients.add(client);
      LOG.info("Reader {} started: {}:{}, topics {}/{}", r.id(), r.host(), r.port(),
          props.mqtt().topicRoot(), r.id());
    }
  }

  @Override
  public void close() {
    clients.forEach(LlrpClient::stop);
    gateways.forEach(MqttGateway::close);
    for (VirtualLlrpReader r : readers) {
      try {
        r.close();
      } catch (IOException e) {
        LOG.debug("Closing reader: {}", e.getMessage());
      }
    }
  }
}