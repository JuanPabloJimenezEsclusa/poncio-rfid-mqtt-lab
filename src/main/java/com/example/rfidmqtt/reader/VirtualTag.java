package com.example.rfidmqtt.reader;

/**
 * A tag in the simulated RF field. TID and USER memory exist so AccessSpec reads have something
 * real to return; they are random hex, as on a factory-blank tag.
 */
public record VirtualTag(String epc, String tid, String user) {
}