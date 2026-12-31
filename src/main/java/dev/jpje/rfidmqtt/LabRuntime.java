package dev.jpje.rfidmqtt;

import java.io.IOException;
import java.net.BindException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.jpje.rfidmqtt.bridge.LlrpClient;
import dev.jpje.rfidmqtt.bridge.MqttGateway;
import dev.jpje.rfidmqtt.reader.VirtualLlrpReader;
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

  public LabRuntime(final LabProperties props) {
    this.props = props;
  }

  public void start() {
    for (final LabProperties.Reader readerConfig : props.readers()) {
      if (!readerConfig.isEnabled()) {
        LOG.info("Reader {} disabled", readerConfig.id());
        continue;
      }
      startReader(readerConfig);
    }
  }

  @Override
  public void close() {
    clients.forEach(LlrpClient::stop);
    gateways.forEach(MqttGateway::close);
    for (final VirtualLlrpReader reader : readers) {
      try {
        reader.close();
      } catch (final IOException exception) {
        LOG.debug("Closing reader: {}", exception.getMessage());
      }
    }
  }

  private void startReader(final LabProperties.Reader readerConfig) {
    final var gateway = new MqttGateway(props.mqtt(), readerConfig.id());
    final VirtualLlrpReader virtual = readerConfig.isVirtual() ? startVirtualReader(readerConfig) : null;
    final var client = new LlrpClient(readerConfig.host(), readerConfig.port(), gateway);
    gateway.attach(client, virtual);
    gateway.connect();
    client.start();
    gateways.add(gateway);
    clients.add(client);
    LOG.info("Reader {} started: {}:{}, topics {}/{}", readerConfig.id(), readerConfig.host(), readerConfig.port(),
      props.mqtt().topicRoot(), readerConfig.id());
  }

  private VirtualLlrpReader startVirtualReader(final LabProperties.Reader readerConfig) {
    final String bind = readerConfig.bindAddress() == null || readerConfig.bindAddress().isBlank()
      ? "127.0.0.1" : readerConfig.bindAddress();
    final var virtual = new VirtualLlrpReader(readerConfig.port(), readerConfig.antennas(),
      readerConfig.reportPeriodMs(), readerConfig.initialTags(), props.scenarios(),
      readerConfig.scenario(), bind);
    try {
      virtual.start();
    } catch (final BindException exception) {
      throw new IllegalStateException("Reader " + readerConfig.id() + " cannot listen on port " + readerConfig.port()
        + ": port already in use. Another instance of the lab is probably running; stop it or"
        + " change lab.readers[" + readerConfig.id() + "].port.", exception);
    } catch (final IOException exception) {
      throw new IllegalStateException("Reader " + readerConfig.id() + " cannot listen on port " + readerConfig.port(),
        exception);
    }
    readers.add(virtual);
    return virtual;
  }

  public List<MqttGateway> getGateways() {
    return Collections.unmodifiableList(gateways);
  }
}
