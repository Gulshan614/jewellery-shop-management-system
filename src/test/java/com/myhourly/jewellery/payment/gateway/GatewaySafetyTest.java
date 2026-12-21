package com.myhourly.jewellery.payment.gateway;

import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GatewaySafetyTest {
    GatewayProperties config(String key,String secret,String url) {
        return new GatewayProperties(true,url,key,secret,"test_whsec_long_fixture_secret_1234567890","sandbox",0,"");
    }
    @Test void liveCredentialsAreRejectedBeforeDatabaseAccess() {
        DataSource source=mock(DataSource.class);
        assertThrows(IllegalStateException.class,()->new GatewayProperties.GatewayGuard(config("key_live","sec_live","https://gateway.example"),source).afterPropertiesSet());
        verifyNoInteractions(source);
    }
    @Test void disabledGatewayDoesNotAccessDatabase() throws Exception {
        DataSource source=mock(DataSource.class);
        new GatewayProperties.GatewayGuard(new GatewayProperties(false,"","","","","sandbox",0,""),source).afterPropertiesSet();
        verifyNoInteractions(source);
    }
    @Test void normalShopDatabaseIsRejected() throws Exception {
        DataSource source=mock(DataSource.class);var connection=mock(java.sql.Connection.class);var metadata=mock(java.sql.DatabaseMetaData.class);
        when(source.getConnection()).thenReturn(connection);when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getURL()).thenReturn("jdbc:mysql://localhost/Jewellery_Shop");when(connection.getCatalog()).thenReturn("Jewellery_Shop");
        assertThrows(IllegalStateException.class,()->new GatewayProperties.GatewayGuard(config("test_key_a","test_sec_a","https://gateway.example"),source).afterPropertiesSet());
    }
    @Test void plaintextRemoteGatewayUrlIsRejected() {
        assertThrows(IllegalStateException.class,()->new GatewayProperties.GatewayGuard(config("test_key_a","test_sec_a","http://gateway.example"),mock(DataSource.class)).afterPropertiesSet());
    }

    GatewayProperties live(String url,long account,String catalog) {
        return new GatewayProperties(true,url,"key_"+"x".repeat(24),"sec_"+"y".repeat(40),
                "whsec_"+"z".repeat(40),"live",account,catalog);
    }
    @Test void liveRequiresHttpsAndExplicitAccountAndCatalog() {
        DataSource source=mock(DataSource.class);
        for(var cfg:java.util.List.of(live("http://127.0.0.1",1,"shop"), live("https://merchant.example",0,"shop"),
                live("https://merchant.example",1,""),live("https://merchant.example",1,"jms_gateway_sandbox_demo"))) {
            assertThrows(IllegalStateException.class,()->new GatewayProperties.GatewayGuard(cfg,source).afterPropertiesSet());
        }
        verifyNoInteractions(source);
    }
    @Test void liveRequiresMatchingMysqlCatalogAndRedactsCredentials() throws Exception {
        var cfg=live("https://merchant.example",1,"shop");
        assertFalse(cfg.toString().contains(cfg.apiSecret()));
        var source=mock(DataSource.class);
        var connection=mock(java.sql.Connection.class);
        var metadata=mock(java.sql.DatabaseMetaData.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getURL()).thenReturn("jdbc:mysql://localhost/shop");
        when(connection.getCatalog()).thenReturn("wrong","shop");
        var guard=new GatewayProperties.GatewayGuard(cfg,source);
        assertThrows(IllegalStateException.class,guard::afterPropertiesSet);
        guard.afterPropertiesSet();
    }
}
