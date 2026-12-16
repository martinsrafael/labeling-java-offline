package com.boarshead.live.server.admin;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ProductsControllerTest {

    static final Path DB;

    static {
        try {
            DB = Files.createTempDirectory("server-test").resolve("test.db");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) {
        registry.add("app.db", DB::toString);
    }

    @Autowired
    MockMvc mvc;

    @Test
    void createdProduct_showsInList() throws Exception {
        mvc.perform(post("/admin/products/new")
                        .param("epn", "TEST-777").param("description", "TEST PRODUCT").param("shelfLifeDays", "30"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/products"));
        mvc.perform(get("/admin/products"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("TEST-777")));
    }

    @Test
    void blankEpn_showsError() throws Exception {
        mvc.perform(post("/admin/products/new").param("epn", " ").param("description", "X").param("shelfLifeDays", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("EPN is required")));
    }

    @Test
    void deletedProduct_leavesList() throws Exception {
        mvc.perform(post("/admin/products/new")
                .param("epn", "DEL-1").param("description", "TO DELETE").param("shelfLifeDays", "5"));
        mvc.perform(post("/admin/products/DEL-1/delete")).andExpect(redirectedUrl("/admin/products"));
        mvc.perform(get("/admin/products"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("DEL-1"))));
    }

    @Test
    void designerRest_servesLabelsAndPlants() throws Exception {
        mvc.perform(get("/labels")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("BX01")));
        mvc.perform(get("/plants")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("DELPHOS")));
    }

    private void expectError(String epn, String gtin, String shelfLife, String text) throws Exception {
        mvc.perform(post("/admin/products/new").param("epn", epn).param("description", "X")
                        .param("gtin", gtin).param("shelfLifeDays", shelfLife))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(text)));
    }

    @Test
    void invalidFields_showErrors() throws Exception {
        expectError("V-1", "123", "1", "GTIN must be exactly 14 digits");
        expectError("V-2", "", "999999999", "must be between 0 and 100000");
        mvc.perform(post("/admin/products/new").param("epn", "V-3").param("description", "x".repeat(201))
                        .param("shelfLifeDays", "1").param("primaryUom", "L".repeat(21)))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("at most 200")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Unit must be at most 20")));
    }

    @Test
    void duplicateCreate_showsAlreadyExists() throws Exception {
        mvc.perform(post("/admin/products/new").param("epn", "DUP-1").param("description", "A").param("shelfLifeDays", "1"));
        mvc.perform(post("/admin/products/new").param("epn", "DUP-1").param("description", "B").param("shelfLifeDays", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("already exists")));
    }

    @Test
    void labelCreateWithIfNoneMatch_duplicateReturns409() throws Exception {
        String body = "{\"id\":\"ZZ01\",\"name\":\"Z\",\"type\":\"box\",\"size\":\"4 × 3 in\","
                + "\"layout\":[{\"field\":\"Prod #\",\"x\":1,\"y\":1,\"size\":\"M\",\"bold\":false}]}";
        var put = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/labels/ZZ01")
                .header("If-None-Match", "*").contentType("application/json").content(body);
        mvc.perform(put).andExpect(status().isCreated());
        mvc.perform(put).andExpect(status().isConflict());
    }
}
