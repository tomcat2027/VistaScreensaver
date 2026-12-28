package cn.hometv.vista;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ModuleScaffoldTest {
    @Test
    public void buildConfigNamespaceMatchesPackage() {
        String expected = BuildConfig.DEBUG ? "cn.hometv.vista.debug" : "cn.hometv.vista";
        assertEquals(expected, BuildConfig.APPLICATION_ID);
    }
}
