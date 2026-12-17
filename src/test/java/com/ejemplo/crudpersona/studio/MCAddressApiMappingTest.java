package com.ejemplo.crudpersona.studio;

import com.ejemplo.crudpersona.studio.MCDocumentStore.MCDefinition;
import com.ejemplo.crudpersona.studio.MCDocumentStore.MCVariable;
import com.ejemplo.crudpersona.studio.MCStudioData.MCApiBinding;
import com.ejemplo.crudpersona.studio.MCStudioData.MCContact;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class MCAddressApiMappingTest {
    static final String DNI = "00000000";
    static final String SHORT = "JR. LOS PINOS 123";
    static final String FULL = "JR. LOS PINOS 123, WANCHAQ, CUSCO, CUSCO";
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path directory;

    // Only the HTTP transport is replaced. Use the actual response parsers and router.
    static MCLookupRouter fixtureRouter(Path directory, String provider, Map<String,String> fields) throws Exception {
        var vault = new MCApiCredentialStore(directory);
        vault.MCadd("Prueba local", provider, "fixture-only");
        MCLookupProvider fixture = new MCLookupProvider() {
            public String MCname() { return provider; }
            public Set<String> MCservices() { return Set.of("DNI", "RUC"); }
            public Map<String,String> MCquery(String service, String number, String ignored) throws Exception {
                var data = new LinkedHashMap<>(fields);
                boolean person = service.equals("DNI");
                if (provider.equals("Factiliza")) {
                    data.put("numero", number);
                    data.put(person ? "nombres" : "nombre_o_razon_social", "PRUEBA");
                    String body = JSON.writeValueAsString(Map.of("success", true, "data", data));
                    var raw = MCFactilizaClient.MCparse(service, number, 200, body).MCdata();
                    return MCApiFieldCatalog.MCnormalizedResponse(provider, service, raw);
                }
                data.put(person ? "dni" : "ruc", number);
                data.put(person ? "nombres" : "razonSocial", "PRUEBA");
                return MCApisPeruProvider.MCparse(service, 200, JSON.writeValueAsString(data), 0);
            }
        };
        return new MCLookupRouter(vault, List.of(fixture));
    }

    @ParameterizedTest @ValueSource(strings = {"Factiliza", "APIsPERU"})
    void differentAddresses(String provider) throws Exception {
        checkDni(provider, Map.of("direccion", SHORT, "direccion_completa", FULL));
    }

    @ParameterizedTest @ValueSource(strings = {"Factiliza", "APIsPERU"})
    void shortOnlyWithLocation(String provider) throws Exception {
        checkDni(provider, Map.of("direccion", SHORT, "distrito", "WANCHAQ",
                "provincia", "CUSCO", "departamento", "CUSCO"));
    }

    @ParameterizedTest @ValueSource(strings = {"Factiliza", "APIsPERU"})
    void fullOnly(String provider) throws Exception {
        checkDni(provider, Map.of("direccion_completa", FULL));
    }

    @ParameterizedTest @ValueSource(strings = {"Factiliza", "APIsPERU"})
    void identicalInJson(String provider) throws Exception {
        checkDni(provider, Map.of("direccion", FULL, "direccion_completa", FULL));
    }

    private void checkDni(String provider, Map<String,String> fields) throws Exception {
        new MCDocumentStore(directory, false);
        var result = fixtureRouter(directory, provider, fields).MCquery("DNI", DNI);
        assertThat(result.MCusable()).isTrue();
        boolean factiliza = provider.equals("Factiliza");
        String prefix = factiliza ? "data." : "";
        for (String key : List.of("direccion", "direccion_completa")) {
            assertThat(result.MCraw().get(prefix + key)).as("JSON %s", key).isEqualTo(fields.get(key));
            // APIsPERU DNI has no catalog paths for these optional synthetic keys.
            assertThat(result.MCvalues().get(key)).as("Catálogo %s", key).isEqualTo(factiliza ? fields.get(key) : null);
            assertThat(result.MCunavailable().contains(key)).isEqualTo(!factiliza || !fields.containsKey(key));
        }
        var contact = MCContactReuse.MCfromApi(result);
        assertThat(contact.MCaddress()).isEqualTo(fields.getOrDefault("direccion_completa", fields.get("direccion")));
        var local = MCContactReuse.MCapiValues(contact);
        for (String key : List.of("direccion", "direccion_completa")) {
            assertThat(local.get(key)).as("Clientes %s", key).isEqualTo(fields.get(key));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"Factiliza", "APIsPERU"})
    void roundTripThroughSqliteAndFormInEitherOrder(String provider) throws Exception {
        var store = new MCDocumentStore(directory);
        var data = new MCStudioData(directory);
        var result = fixtureRouter(directory, provider, Map.of("direccion", SHORT, "direccion_completa", FULL))
                .MCquery("DNI", DNI);
        data.MCupsertContact(MCContactReuse.MCfromApi(result));
        var saved = new MCStudioData(directory).MCmatchingContact("Persona", "DNI", DNI);
        assertThat(saved.MCaddress()).isEqualTo(FULL);
        var extras = JSON.readTree(saved.MCextrasJson());
        assertThat(extras.path("direccion").asText()).isEqualTo(SHORT);
        assertThat(extras.path("direccion_completa").asText()).isEqualTo(FULL);
        var definitions = store.MCdefinitions();
        for (var order : List.of(List.of("dni", "direccion", "direccion_completa"),
                                 List.of("dni", "direccion_completa", "direccion"))) {
            var variables = new ArrayList<MCVariable>();
            var api = new LinkedHashMap<String,MCApiBinding>();
            for (String key : order) {
                MCDefinition def = definitions.stream().filter(d -> d.MCkey().equals(key)).findFirst().orElseThrow();
                variables.add(new MCVariable(-def.MCid(), 1, key, def.MClabel(), def.MCtype(), "", false, variables.size()));
                api.put(key, data.MCapiBinding(def.MCid()));
            }
            var bindings = MCContactReuse.MCformBindings(1, variables, List.of(), List.of(), api, definitions);
            var values = MCContactReuse.MCvaluesFor(saved, bindings);
            assertThat(values).containsEntry("direccion", SHORT).containsEntry("direccion_completa", FULL);
            MCContactReuse.MCsave(data, bindings, values, Map.of(), definitions);
            saved = data.MCmatchingContact("Persona", "DNI", DNI);
            assertThat(saved.MCaddress()).isEqualTo(FULL);
            assertThat(MCContactReuse.MCapiValues(saved)).containsEntry("direccion", SHORT).containsEntry("direccion_completa", FULL);
        }
        assertThat(data.MCcontacts()).hasSize(1);
    }

    @Test void seedBindsEachAddressToItsOwnField() throws Exception {
        var store = new MCDocumentStore(directory);
        var data = new MCStudioData(directory);
        var definitions = store.MCdefinitions();
        for (String service : List.of("DNI", "RUC")) {
            for (String field : List.of("direccion", "direccion_completa")) {
                String key = service.equals("DNI") ? field : "ruc_" + field;
                var def = definitions.stream().filter(d -> d.MCkey().equals(key)).findFirst().orElseThrow();
                assertThat(data.MCapiBinding(def.MCid())).isEqualTo(new MCApiBinding(def.MCid(), service, "field:" + field));
                assertThat(MCFactilizaFields.MCpaths(service)).contains("data." + field);
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"Factiliza", "APIsPERU"})
    void rucUsesProviderSpecificPaths(String provider) throws Exception {
        new MCDocumentStore(directory, false);
        var result = fixtureRouter(directory, provider, Map.of("direccion", SHORT, "direccion_completa", FULL))
                .MCquery("RUC", "00000000000");
        assertThat(result.MCvalues()).containsEntry("direccion", SHORT);
        assertThat(result.MCvalues().get("direccion_completa")).isEqualTo(provider.equals("Factiliza") ? FULL : null);
        assertThat(MCContactReuse.MCapiValues(MCContactReuse.MCfromApi(result)))
                .containsEntry("direccion", SHORT).containsEntry("direccion_completa", FULL);
    }

    @Test void manualContactCanStillUseItsOnlyAddress() {
        var contact = new MCContact(0, "Persona", "PRUEBA", "", "DNI", DNI, SHORT, "", "{}");
        assertThat(MCContactReuse.MCapiValues(contact)).containsEntry("direccion", SHORT).containsEntry("direccion_completa", SHORT);
    }

    @Test void unboundAddressKeysRemainDistinctAlongsideGenericDomicilio() throws Exception {
        new MCDocumentStore(directory, false);
        var data = new MCStudioData(directory);
        var contact = new MCContact(0, "Persona", "PRUEBA", "", "DNI", DNI, FULL, "",
                JSON.writeValueAsString(Map.of("direccion", SHORT, "direccion_completa", FULL)));
        data.MCsaveContact(contact);
        var variables = List.of("dni", "direccion", "direccion_completa", "domicilio").stream()
                .map(key -> new MCVariable(0, 1, key, key, "Texto", "", false, 1)).toList();
        var bindings = MCContactReuse.MCformBindings(1, variables, List.of(), List.of(), Map.of());
        var values = MCContactReuse.MCvaluesFor(contact, bindings);
        assertThat(values)
                .containsEntry("direccion", SHORT).containsEntry("direccion_completa", FULL).containsEntry("domicilio", FULL);
        MCContactReuse.MCsave(data, bindings, values, Map.of());
        var saved = data.MCmatchingContact("Persona", "DNI", DNI);
        assertThat(MCContactReuse.MCvaluesFor(saved, bindings)).isEqualTo(values);
    }

    @Test void reopeningAClientDocumentDoesNotReadFullAddressAsStreet() throws Exception {
        new MCDocumentStore(directory, false);
        var data = new MCStudioData(directory);
        var contact = new MCContact(0, "Persona", "PRUEBA", "", "DNI", DNI, FULL, "",
                JSON.writeValueAsString(Map.of("direccion_completa", FULL)));
        assertThat(data.MCcontactValue(contact, "direccion_completa")).isEqualTo(FULL);
        assertThat(data.MCcontactValue(contact, "direccion")).isEmpty();
        assertThat(data.MCcontactValue(contact, "domicilio")).isEqualTo(FULL);
    }
}
