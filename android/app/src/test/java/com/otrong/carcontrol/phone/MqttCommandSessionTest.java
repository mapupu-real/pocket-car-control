package com.otrong.carcontrol.phone;

import org.junit.Test;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import static org.junit.Assert.*;

public class MqttCommandSessionTest {
    @Test public void reconnectRequestsCleanSession() { assertTrue(MqttGatewayService.commandSessionOptions().isCleanSession()); }
    @Test public void retainedDeliveryCannotEnterAdmission() {
        MqttMessage msg = new MqttMessage();
        assertTrue(MqttGatewayService.admitsDelivery(msg));
        msg.setRetained(true);
        assertFalse(MqttGatewayService.admitsDelivery(msg));
        assertFalse(MqttGatewayService.admitsDelivery(null));
    }
}
