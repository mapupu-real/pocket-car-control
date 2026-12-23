package com.otrong.carcontrol.phone;

import org.junit.Test;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import static org.junit.Assert.*;

public class MqttCommandSessionTest {
    @Test public void reconnectRequestsCleanSession() {
        assertTrue(MqttGatewayService.commandSessionOptions(false).isCleanSession());
        assertTrue(MqttGatewayService.commandSessionOptions(true).isCleanSession());
    }

    @Test public void transportUsesEditedEndpointAndSurvivesToggle() {
        for (boolean tls : new boolean[]{true, false}) {
            var config = new MqttGatewayConfig.Values(false, " broker.example ", 9443, "", "", "", false, tls);
            assertEquals(tls ? "ssl://broker.example:9443" : "tcp://broker.example:9443",
                    config.withEnabled(true).brokerUri());
            assertTrue(config.validHost());
        }
        assertFalse(new MqttGatewayConfig.Values(true, "host@other", 8883, "", "", "", false, true).validHost());
    }

    @Test public void tlsUsesPlatformTrustAndEndpointIdentification() {
        var options = MqttGatewayService.commandSessionOptions(true);
        assertTrue(options.isHttpsHostnameVerificationEnabled());
        assertTrue(options.getSocketFactory() instanceof javax.net.ssl.SSLSocketFactory);
        assertNull(options.getSSLHostnameVerifier());
        assertNull(MqttGatewayService.commandSessionOptions(false).getSocketFactory());
    }
    @Test public void retainedDeliveryCannotEnterAdmission() {
        MqttMessage msg = new MqttMessage();
        assertTrue(MqttGatewayService.admitsDelivery(msg));
        msg.setRetained(true);
        assertFalse(MqttGatewayService.admitsDelivery(msg));
        assertFalse(MqttGatewayService.admitsDelivery(null));
    }
}
