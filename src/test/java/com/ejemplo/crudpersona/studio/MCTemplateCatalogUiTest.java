package com.ejemplo.crudpersona.studio;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import com.ejemplo.crudpersona.studio.MCDocumentStore.*;
import com.ejemplo.crudpersona.studio.MCStudioData.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class MCTemplateCatalogUiTest {
    @TempDir Path MCtemp;

    @BeforeAll static void MCstartToolkit()throws Exception{
        if(System.getProperty("javafx.cachedir")==null)System.setProperty("javafx.cachedir",Path.of(System.getProperty("java.io.tmpdir"),"document-studio-javafx-tests").toString());
        Platform.startup(()->{Platform.setImplicitExit(false);Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());});
    }
    @AfterAll static void MCstopToolkit(){Platform.exit();}

    @ParameterizedTest @ValueSource(strings = {"DNI", "RUC"})
    void savingClientNotesPreservesBothAddresses(String service) throws Exception {
        var store = new MCDocumentStore(MCtemp);
        var data = new MCStudioData(MCtemp);
        var json = new ObjectMapper();
        String kind = service.equals("DNI") ? "Persona" : "Empresa";
        String number = service.equals("DNI") ? MCAddressApiMappingTest.DNI : "0".repeat(11);
        var extras = json.createObjectNode().put("direccion", MCAddressApiMappingTest.SHORT)
                .put("direccion_completa", MCAddressApiMappingTest.FULL).put("notas", "Original");
        var original = data.MCsaveContact(new MCContact(0, kind, "PRUEBA", "", service, number,
                MCAddressApiMappingTest.FULL, "", extras.toString()));
        MCfx(() -> {
            var stage = new Stage();
            try {
                var window = new MCStudioWindow(stage, store);
                stage.setScene(MCscene(window));
                MCinvoke(window, "MCshowContacts");
                ListView<MCContact> clients = MCvalue(window, "MCcontactList");
                clients.getSelectionModel().select(original);
                ((Button) MCvalue(window, "MCclientDetailsToggle")).fire();
                BorderPane details = MCvalue(window, "MCclientDetailsPane");
                TextArea editor = MCvalue(window, "MCcontactExtras");
                var loaded = (ObjectNode) json.readTree(editor.getText());
                assertThat(loaded).isEqualTo(extras);
                editor.setText(loaded.put("notas", "Actualizada").toString());
                details.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(button -> "Guardar cliente".equals(button.getText())).findFirst().orElseThrow().fire();
                return null;
            } finally {
                stage.close();
            }
        });
        var saved = new MCStudioData(MCtemp).MCmatchingContact(kind, service, number);
        assertThat(saved.MCid()).isEqualTo(original.MCid());
        assertThat(saved.MCaddress()).isEqualTo(MCAddressApiMappingTest.FULL);
        assertThat(json.readTree(saved.MCextrasJson())).isEqualTo(extras.put("notas", "Actualizada"));
        assertThat(MCContactReuse.MCapiValues(saved)).containsEntry("direccion", MCAddressApiMappingTest.SHORT)
                .containsEntry("direccion_completa", MCAddressApiMappingTest.FULL);
    }

    @ParameterizedTest
    @CsvSource({"Factiliza, DNI", "APIsPERU, DNI", "Factiliza, RUC", "APIsPERU, RUC"})
    void keepsBothAddressesOnFirstLookupAndLocalReuse(String provider, String service) throws Exception {
        var store = new MCDocumentStore(MCtemp);
        boolean company = service.equals("RUC");
        String source = company ? "ruc" : "dni";
        String number = company ? "0".repeat(11) : MCAddressApiMappingTest.DNI;
        String streetKey = company ? "ruc_direccion" : "direccion";
        String fullKey = company ? "ruc_direccion_completa" : "direccion_completa";
        var template = MCtemplate(store, "Domicilio", "{{%s}} {{%s}} {{%s}}".formatted(source, streetKey, fullKey));
        store.MCsetTemplateGroups(template.MCid(), List.of(store.MCsaveGroup(0, "Cartas").MCid()));
        int position = 0;
        for (String key : List.of(source, streetKey, fullKey)) {
            var def = store.MCdefinitions().stream().filter(d -> d.MCkey().equals(key)).findFirst().orElseThrow();
            store.MCbindDefinition(template.MCid(), def.MCid(), false, ++position);
        }
        var router = MCAddressApiMappingTest.fixtureRouter(MCtemp, provider, Map.of(
                "direccion", MCAddressApiMappingTest.SHORT, "direccion_completa", MCAddressApiMappingTest.FULL));
        var window = MCfx(() -> {
            var stage = new Stage();
            var created = new MCStudioWindow(stage, store, router);
            stage.setScene(MCscene(created));
            return created;
        });
        try {
            var completed = new CompletableFuture<Void>();
            MCfx(() -> {
                MCinvoke(window, "MCshowGenerator");
                ComboBox<MCTemplate> templates = MCvalue(window, "MCgenerateTemplate");
                templates.getSelectionModel().selectFirst();
                MCinvoke(window, "MCbuildDynamicForm");
                Label status = MCvalue(window, "MCstatus");
                status.textProperty().addListener((observable, old, text) -> {
                    if (text.startsWith("Respondió " + provider)) completed.complete(null);
                });
                Map<String,Control> fields = MCvalue(window, "MCinputs");
                ((TextField) fields.get(source)).setText(number);
                return null;
            });
            completed.get(20, TimeUnit.SECONDS);
            MCfx(() -> {
                Map<String,Control> fields = MCvalue(window, "MCinputs");
                var identifier = (TextField) fields.get(source);
                var street = (TextField) fields.get(streetKey);
                var full = (TextField) fields.get(fullKey);
                assertThat(street.getText()).isEqualTo(MCAddressApiMappingTest.SHORT);
                assertThat(full.getText()).isEqualTo(MCAddressApiMappingTest.FULL);
                identifier.clear();
                street.clear();
                full.clear();
                identifier.setText(number);
                assertThat(((Label) MCvalue(window, "MCstatus")).getText()).isEqualTo("Datos cargados desde Clientes locales");
                assertThat(street.getText()).isEqualTo(MCAddressApiMappingTest.SHORT);
                assertThat(full.getText()).isEqualTo(MCAddressApiMappingTest.FULL);
                return null;
            });
            assertThat(new MCApiCredentialStore(MCtemp).MCcredentials().get(0).MCrequests()).isOne();
        } finally {
            MCfx(() -> { ((Stage) MCvalue(window, "MCstage")).close(); return null; });
        }
    }

    @Test void MClibraryAlwaysShowsAllTemplatesAndHighlightsOnlyMembersOfTheSelectedRealGroup()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCfirst=MCtemplate(MCstore,"Solicitud","Plantilla"),MCsecond=MCtemplate(MCstore,"Carta","Plantilla"),MCunassigned=MCtemplate(MCstore,"Libre","Plantilla");
        MCTemplateGroup MCrequests=MCstore.MCsaveGroup(0,"Solicitudes"),MCletters=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCfirst.MCid(),List.of(MCrequests.MCid()));MCstore.MCsetTemplateGroups(MCsecond.MCid(),List.of(MCletters.MCid()));
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));
            try{
                MCinvoke(MCwindow,"MCshowLibrary");ListView<MCTemplateGroup> MCgroups=MCvalue(MCwindow,"MCgroupList");ListView<MCTemplate> MCcatalog=MCvalue(MCwindow,"MClibraryList");
                assertThat(MCgroups.getItems()).containsExactlyElementsOf(MCstore.MCgroups());assertThat(MCcatalog.getItems()).extracting(MCTemplate::MCid).containsExactlyInAnyOrder(MCfirst.MCid(),MCsecond.MCid(),MCunassigned.MCid());
                MCgroups.getSelectionModel().select(MCgroups.getItems().stream().filter(MCg->MCg.MCid()==MCrequests.MCid()).findFirst().orElseThrow());
                assertThat(MCcatalog.getItems()).extracting(MCTemplate::MCid).containsExactly(MCfirst.MCid(),MCsecond.MCid(),MCunassigned.MCid());ListCell<MCTemplate> MCcell=MCcatalog.getCellFactory().call(MCcatalog);MCupdateCell(MCcell,MCfirst);assertThat(MCcell.getStyleClass()).contains("library-associated");MCupdateCell(MCcell,MCsecond);assertThat(MCcell.getStyleClass()).doesNotContain("library-associated");
                MCgroups.getSelectionModel().select(MCgroups.getItems().stream().filter(MCg->MCg.MCid()==MCletters.MCid()).findFirst().orElseThrow());
                assertThat(MCcatalog.getItems()).extracting(MCTemplate::MCid).containsExactly(MCsecond.MCid(),MCunassigned.MCid(),MCfirst.MCid());MCupdateCell(MCcell,MCfirst);assertThat(MCcell.getStyleClass()).doesNotContain("library-associated");MCupdateCell(MCcell,MCsecond);assertThat(MCcell.getStyleClass()).contains("library-associated");
                TextField MCsearch=MCvalue(MCwindow,"MClibrarySearch");MCsearch.setText("sol");assertThat(MCcatalog.getItems()).extracting(MCTemplate::MCid).containsExactly(MCfirst.MCid());MCsearch.clear();assertThat(MCcatalog.getItems()).hasSize(3);
                for(MCTemplateGroup MCgroup:MCstore.MCgroups())MCstore.MCdeleteGroup(MCgroup.MCid(),null);MCinvoke(MCwindow,"MCrefreshLibrary");assertThat(MCgroups.getItems()).isEmpty();assertThat(MCcatalog.getItems()).hasSize(3);MCupdateCell(MCcell,MCsecond);assertThat(MCcell.getStyleClass()).doesNotContain("library-associated");
                MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();BorderPane MCpage=MCvalue(MCwindow,"MClibraryPage");assertThat(MCbuttonLabels(MCpage)).containsExactlyInAnyOrder("Nuevo grupo","Renombrar grupo","Eliminar grupo","Abrir en editor","Renombrar plantilla","Duplicar plantilla","Eliminar plantilla","Añadir plantilla al grupo","Quitar del grupo");
            }finally{MCstage.close();}return null;
        });
    }

    @Test void MCgeneratorContainsOnlyRealGroupsAndTheirRealTemplatesAndBuildsActualMarkers()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCfirst=MCtemplate(MCstore,"Carta","{{cliente_dni}} {{nombre}}"),MCsecond=MCtemplate(MCstore,"Contrato","Otro"),MCunassigned=MCtemplate(MCstore,"Sin asignar","Otro");
        MCTemplateGroup MCa=MCstore.MCsaveGroup(0,"A"),MCb=MCstore.MCsaveGroup(0,"B");MCstore.MCsetTemplateGroups(MCfirst.MCid(),List.of(MCa.MCid()));MCstore.MCsetTemplateGroups(MCsecond.MCid(),List.of(MCb.MCid()));
        MCstore.MCsaveVariable(new MCVariable(0,MCfirst.MCid(),"nombre","Nombre","Texto corto","",false,1));MCstore.MCsaveDefinition(new MCDefinition(0,"cliente_dni","DNI del cliente","Texto corto",""));
        MCstore.MCsaveKind(new MCKind(0,"Registro antiguo","","",MCfirst.MCid(),"campo_antiguo",true));
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));
            try{
                MCinvoke(MCwindow,"MCshowGenerator");ComboBox<MCTemplateGroup> MCgroups=MCvalue(MCwindow,"MCgenerateGroup");ComboBox<MCTemplate> MCchoices=MCvalue(MCwindow,"MCgenerateTemplate");assertThat(MCgroups.getItems()).containsExactlyElementsOf(MCstore.MCgroups());assertThat(MCchoices.getItems()).extracting(MCTemplate::MCid).containsExactly(MCfirst.MCid());
                MCchoices.getSelectionModel().selectFirst();MCinvoke(MCwindow,"MCbuildDynamicForm");Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");assertThat(MCfields.keySet()).containsExactlyInAnyOrder("nombre","cliente_dni");MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();assertThat(MCbuttonLabels((BorderPane)MCvalue(MCwindow,"MCgeneratorPage"))).contains("Consultar API","Abrir en Word","Imprimir").doesNotContain("Previsualizar","Guardar DOCX","Guardar PDF");
                MCgroups.getSelectionModel().select(MCgroups.getItems().stream().filter(MCg->MCg.MCid()==MCb.MCid()).findFirst().orElseThrow());assertThat(MCchoices.getItems()).extracting(MCTemplate::MCid).containsExactly(MCsecond.MCid());
                TextField MCsearch=MCvalue(MCwindow,"MCgenerateSearch");MCsearch.setText("carta");assertThat(MCchoices.getItems()).isEmpty();MCsearch.clear();MCgroups.getSelectionModel().selectFirst();MCsearch.setText("CaRtA");assertThat(MCchoices.getItems()).extracting(MCTemplate::MCid).containsExactly(MCfirst.MCid());assertThat(MCchoices.getItems()).extracting(MCTemplate::MCid).doesNotContain(MCunassigned.MCid());
            }finally{MCstage.close();}return null;
        });
    }

    @Test void MCsettingsLayoutKeepsExactlyThreeScopesAndButtonStylesInBothThemes()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCtemplate(MCstore,"Carta","Contenido");MCstore.MCsaveGroup(0,"Cartas");
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);Scene MCscene=MCscene(MCwindow);MCstage.setScene(MCscene);
            try{
                MCinvoke(MCwindow,"MCshowSettings");ComboBox<String> MCscope=MCvalue(MCwindow,"MCexportScope");ComboBox<MCTemplate> MCtemplates=MCvalue(MCwindow,"MCexportTemplate");ComboBox<MCTemplateGroup> MCgroups=MCvalue(MCwindow,"MCexportGroup");
                assertThat(MCscope.getItems()).containsExactly("Solo una plantilla","Todas las plantillas de un grupo","Todas las plantillas");assertThat(MCtemplates.isDisabled()).isFalse();assertThat(MCgroups.isDisabled()).isTrue();
                MCscope.getSelectionModel().select(1);assertThat(MCtemplates.isDisabled()).isTrue();assertThat(MCgroups.isDisabled()).isFalse();MCscope.getSelectionModel().select(2);assertThat(MCtemplates.isDisabled()).isTrue();assertThat(MCgroups.isDisabled()).isTrue();
                ComboBox<String> MCconflicts=MCvalue(MCwindow,"MCimportConflict");assertThat(MCconflicts.getItems()).containsExactly("Conservar existentes","Reemplazar existentes");
                for(boolean MCdark:List.of(false,true)){
                    Application.setUserAgentStylesheet(MCdark?new PrimerDark().getUserAgentStylesheet():new PrimerLight().getUserAgentStylesheet());MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();
                    assertThat(MCwindow.MCroot().lookupAll(".transfer-card")).hasSize(3);
                    Button MCimporting=MCwindow.MCroot().lookupAll(".button").stream().filter(MCn->MCn instanceof Button MCb&&MCb.getText().equals("Importar archivo (.zip)")).map(MCn->(Button)MCn).findFirst().orElseThrow();
                    assertThat(MCimporting.getStyleClass()).contains("button","primary-btn");assertThat(MCimporting.getMinHeight()).isGreaterThanOrEqualTo(36);assertThat(MCimporting.getBackground()).isNotNull();
                    VBox MCsidebar=MCvalue(MCwindow,"MCsidebar");assertThat(MCsidebar.getPrefWidth()).isEqualTo(242);
                    for(String MCview:List.of("MCshowGenerator","MCshowDefinitions","MCshowLibrary","MCshowEditor","MCshowContacts","MCshowHistory","MCshowApi","MCshowSettings")){
                        MCinvoke(MCwindow,MCview);MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();
                        assertThat(((Label)MCvalue(MCwindow,"MCstatus")).getText()).doesNotContain(MCstore.MCdirectory().toString());
                        MCsnapshot(MCwindow,MCview+(MCdark?"-dark":"-light"));
                    }
                }
            }finally{MCstage.close();}
            return null;
        });
    }

    @Test void MCgenerationUsesLocalExtrasThenSavesManualChangesAndApiResultsWithoutConfirmation()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCApiCredentialStore MCvault=new MCApiCredentialStore(MCtemp);MCvault.MCadd("Prueba","Factiliza","fixture-token");
        MCTemplate MCtemplate=MCtemplate(MCstore,"Carta","{{dni}} {{nombre}} {{direccion}} {{ubigeo}}");
        MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        List<MCVariable> MCvariables=new ArrayList<>();int MCposition=1;
        for(String MCkey:List.of("dni","nombre","direccion","ubigeo"))MCvariables.add(MCstore.MCsaveVariable(new MCVariable(0,MCtemplate.MCid(),MCkey,MCkey,switch(MCkey){case "dni"->"DNI";case "direccion"->"Domicilio";default->"Texto corto";},"",false,MCposition++)));
        for(MCVariable MCv:MCvariables)MCdata.MCsaveApiBinding(new MCApiBinding(MCstore.MCdefinitionId(MCv.MCid()),"DNI","field:"+switch(MCv.MCkey()){case "dni"->"numero";case "nombre"->"nombres";case "direccion"->"direccion";default->"ubigeo";}));
        MCdata.MCsaveContact(new MCContact(0,"Persona","Ana","Pérez","DNI","12345678","Lima","","{\"ubigeo\":\"150101\",\"data.extra\":\"valor\"}"));
        AtomicInteger MCcalls=new AtomicInteger();AtomicReference<Map<String,String>> MCresponse=new AtomicReference<>(Map.of("data.numero","87654321","data.nombres","María","data.apellido_paterno","Ruiz","data.direccion","Cusco","data.ubigeo[2]","080101","data.extra","conservado"));
        MCLookupProvider MCprovider=new MCLookupProvider(){public String MCname(){return "Factiliza";}public Set<String> MCservices(){return Set.of("DNI","RUC");}public Map<String,String> MCquery(String MCservice,String MCidentifier,String MCtoken){MCcalls.incrementAndGet();return MCresponse.get();}};
        MCLookupRouter MCrouter=new MCLookupRouter(MCvault,List.of(MCprovider));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore,MCrouter);MCstage.setScene(MCscene(MCcreated));return MCcreated;});
        try{
            MCfx(()->{
                MCinvoke(MCwindow,"MCshowGenerator");ComboBox<MCTemplate> MCtemplates=MCvalue(MCwindow,"MCgenerateTemplate");MCtemplates.getSelectionModel().selectFirst();MCinvoke(MCwindow,"MCbuildDynamicForm");MCTemplate MCselected=MCtemplates.getValue();Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");
                TextField MCdni=(TextField)MCfields.get("dni");MCdni.setText("12345678");
                MCinvoke(MCwindow,"MClookupForField",new Class<?>[]{MCTemplate.class,MCVariable.class,TextField.class,String.class},MCselected,MCvariables.get(0),MCdni,"DNI");
                assertThat(MCcalls).hasValue(0);assertThat(((TextField)MCfields.get("nombre")).getText()).isEqualTo("Ana");assertThat(((TextArea)MCfields.get("direccion")).getText()).isEqualTo("Lima");assertThat(((TextField)MCfields.get("ubigeo")).getText()).isEqualTo("150101");assertThat(((Label)MCvalue(MCwindow,"MCstatus")).getText()).isEqualTo("Datos cargados desde Clientes locales");
                ((TextField)MCfields.get("nombre")).setText("Ana actualizada");((TextArea)MCfields.get("direccion")).setText("Arequipa");MCinvoke(MCwindow,"MCmakePreview");assertThat((byte[])MCvalue(MCwindow,"MCgeneratedBytes")).isNotEmpty();
                MCContact MCsaved=MCdata.MCmatchingContact("Persona","DNI","12345678");assertThat(MCsaved.MCgiven()).isEqualTo("Ana actualizada");assertThat(MCsaved.MCaddress()).isEqualTo("Arequipa");assertThat(MCsaved.MCextrasJson()).contains("150101","data.extra");MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();MCsnapshot(MCwindow,"generator-with-data");return null;
            });
            CompletableFuture<MCLookupRouter.MCResult> MCqueried=new CompletableFuture<>();MCfx(()->{MCinvoke(MCwindow,"MCrunApiQuery",new Class<?>[]{String.class,String.class,Long.class,Consumer.class},"DNI","87654321",null,(Consumer<MCLookupRouter.MCResult>)MCr->{try{MCinvoke(MCwindow,"MCshowApiResult",new Class<?>[]{MCLookupRouter.MCResult.class},MCr);MCqueried.complete(MCr);}catch(Exception MCe){MCqueried.completeExceptionally(MCe);}});return null;});MCqueried.get(20,TimeUnit.SECONDS);
            MCContact MCsaved=MCdata.MCmatchingContact("Persona","DNI","87654321");assertThat(MCsaved.MCgiven()).isEqualTo("María");assertThat(MCsaved.MCfamily()).isEqualTo("Ruiz");assertThat(MCsaved.MCextrasJson()).contains("data.extra","conservado","080101");
            MCfx(()->{assertThat(((Label)MCvalue(MCwindow,"MCapiSaved")).getText()).isEqualTo("✓ Guardado automáticamente en Clientes");return null;});assertThat(MCdata.MCcontacts()).hasSize(2);
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCopeningAndPrintingSaveNamedIdentifierFormsAndAllExtrasBeforeDispatch()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCTemplate MCtemplate=MCtemplate(MCstore,"Documento","{{documento}} {{cliente}} {{apellidos}} {{direccion}} {{referencia}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Documentos");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        for(String MCkey:List.of("documento","cliente","apellidos","direccion","referencia"))MCstore.MCsaveVariable(new MCVariable(0,MCtemplate.MCid(),MCkey,MCkey.equals("documento")?"DNI del cliente":MCkey,"Texto corto","",false,1));
        List<Path> MCopened=new ArrayList<>(),MCprinted=new ArrayList<>();MCStudioWindow.MCDocumentActions MCactions=new MCStudioWindow.MCDocumentActions(){
            public void MCopen(Path MCfile)throws Exception{assertThat(MCdata.MCmatchingContact("Persona","DNI","12345678").MCgiven()).isEqualTo("Ana");MCopened.add(MCfile);}
            public void MCprint(Path MCfile)throws Exception{assertThat(MCdata.MCmatchingContact("Persona","DNI","12345678").MCgiven()).isEqualTo("Ana nueva");MCprinted.add(MCfile);}
        };
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore,null,MCactions);MCstage.setScene(MCscene(MCwindow));
            try{
                MCinvoke(MCwindow,"MCshowGenerator");ComboBox<MCTemplate> MCchoices=MCvalue(MCwindow,"MCgenerateTemplate");MCchoices.getSelectionModel().selectFirst();MCinvoke(MCwindow,"MCbuildDynamicForm");Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");
                ((TextField)MCfields.get("documento")).setText("12345678");((TextField)MCfields.get("cliente")).setText("Ana");((TextField)MCfields.get("apellidos")).setText("Pérez");((TextField)MCfields.get("direccion")).setText("Lima");((TextField)MCfields.get("referencia")).setText("Puerta azul");
                MCinvoke(MCwindow,"MCopenGeneratedInWord");assertThat(MCopened).hasSize(1);assertThat(MCopened.get(0).getFileName().toString()).startsWith("documento-").endsWith(".docx");try(XWPFDocument MCdoc=MCDocumentEngine.MCopen(Files.readAllBytes(MCopened.get(0)))){assertThat(MCdoc.getParagraphs().get(0).getText()).contains("Ana","Puerta azul");}
                ((TextField)MCfields.get("cliente")).setText("Ana nueva");((TextField)MCfields.get("referencia")).setText("Puerta verde");MCinvoke(MCwindow,"MCprintGenerated");assertThat(MCprinted).hasSize(1);assertThat(Files.readAllBytes(MCprinted.get(0))).startsWith("%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                assertThat(MCdata.MCcontacts()).hasSize(1);MCContact MCcontact=MCdata.MCmatchingContact("Persona","DNI","12345678");assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(MCcontact.MCextrasJson()).path("referencia").asText()).isEqualTo("Puerta verde");
                ((TextField)MCfields.get("documento")).clear();((TextField)MCfields.get("cliente")).clear();((TextField)MCfields.get("referencia")).clear();((TextField)MCfields.get("documento")).setText("12345678");assertThat(((TextField)MCfields.get("cliente")).getText()).isEqualTo("Ana nueva");assertThat(((TextField)MCfields.get("referencia")).getText()).isEqualTo("Puerta verde");
                MCinvoke(MCwindow,"MCshowContacts");MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();((Button)MCvalue(MCwindow,"MCclientDetailsToggle")).fire();MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();assertThat(MCbuttonLabels((BorderPane)MCvalue(MCwindow,"MCcontactsPage"))).containsExactlyInAnyOrder("Guardar cliente","Eliminar cliente","Nueva persona","Asignar / Actualizar","Quitar","Volver a documentos");ListView<MCContact> MCclients=MCvalue(MCwindow,"MCcontactList");assertThat(MCclients.getItems()).hasSize(1);assertThat(MCclients.getSelectionModel().getSelectedItem()).isNotNull();
                ((TextField)MCvalue(MCwindow,"MCcontactGiven")).setText("Editada en Clientes");MCinvoke(MCwindow,"MCsaveContact");assertThat(MCdata.MCcontacts()).hasSize(1);assertThat(MCdata.MCmatchingContact("Persona","DNI","12345678").MCgiven()).isEqualTo("Editada en Clientes");
                TextField MCsearch=MCvalue(MCwindow,"MCcontactSearch");MCsearch.setText("inexistente");assertThat(MCclients.getItems()).isEmpty();MCsearch.clear();assertThat(MCclients.getItems()).hasSize(1);MCinvoke(MCwindow,"MCdeleteContact");assertThat(MCdata.MCcontacts()).isEmpty();
            }finally{MCstage.close();for(Path MCfile:MCopened)Files.deleteIfExists(MCfile);for(Path MCfile:MCprinted)Files.deleteIfExists(MCfile);}return null;
        });
    }

    @Test void MCenteringCompleteRucAutomaticallyQueriesOnlyOnceThenReusesLocalData()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCTemplate MCtemplate=MCtemplate(MCstore,"Empresa","{{ruc_empresa}} {{razon_social}} {{direccion}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Empresas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        for(String MCkey:List.of("ruc_empresa","razon_social","direccion"))MCstore.MCsaveVariable(new MCVariable(0,MCtemplate.MCid(),MCkey,MCkey,"Texto corto","",false,1));
        MCApiCredentialStore MCvault=new MCApiCredentialStore(MCtemp);MCvault.MCadd("Prueba","Factiliza","fixture-token");AtomicInteger MCcalls=new AtomicInteger();MCLookupProvider MCprovider=new MCLookupProvider(){public String MCname(){return "Factiliza";}public Set<String> MCservices(){return Set.of("RUC");}public Map<String,String> MCquery(String MCservice,String MCnumber,String MCcredential){MCcalls.incrementAndGet();return Map.of("data.numero",MCnumber,"data.nombre_o_razon_social","ACME","data.direccion","Cusco");}};
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore,new MCLookupRouter(MCvault,List.of(MCprovider)));MCstage.setScene(MCscene(MCcreated));return MCcreated;});
        CompletableFuture<Void> MCcompleted=new CompletableFuture<>();
        try{
            MCfx(()->{MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().selectFirst();MCinvoke(MCwindow,"MCbuildDynamicForm");Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");((TextField)MCfields.get("razon_social")).textProperty().addListener((MCo,MCa,MCb)->{if(MCb.equals("ACME"))MCcompleted.complete(null);});((TextField)MCfields.get("razon_social")).setText("Dato anterior");((TextField)MCfields.get("ruc_empresa")).setText("20123456789");return null;});MCcompleted.get(20,TimeUnit.SECONDS);
            MCfx(()->{assertThat(MCcalls).hasValue(1);assertThat(MCdata.MCmatchingContact("Empresa","RUC","20123456789").MCgiven()).isEqualTo("ACME");Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");assertThat(((TextField)MCfields.get("direccion")).getText()).isEqualTo("Cusco");((TextField)MCfields.get("ruc_empresa")).clear();((TextField)MCfields.get("razon_social")).clear();((TextField)MCfields.get("ruc_empresa")).setText("20123456789");assertThat(((TextField)MCfields.get("razon_social")).getText()).isEqualTo("ACME");assertThat(((Label)MCvalue(MCwindow,"MCstatus")).getText()).isEqualTo("Datos cargados desde Clientes locales");assertThat(MCcalls).hasValue(1);return null;});
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCdeletingTemplateRequiresConfirmationAndKeepsGeneratedDocuments()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCTemplate MCtemplate=MCtemplate(MCstore,"Carta","Documento");MCdata.MCsaveHistory(new MCHistory(0,"Carta generada",MCtemplate.MCid(),1,null,"{}",null,null,MCtemplate.MCedited(),null));
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));
            try{
                MCinvoke(MCwindow,"MCshowLibrary");ListView<MCTemplate> MCcatalog=MCvalue(MCwindow,"MClibraryList");MCcatalog.getSelectionModel().selectFirst();
                AtomicReference<Throwable> MCproblem=MCanswerDialog(ButtonType.CANCEL,MCpane->{assertThat(MCpane.getContentText()).contains("Historial","conservarán");assertThat(MCstore.MCtemplates()).hasSize(1);});
                MCinvoke(MCwindow,"MCremoveLibraryTemplate");assertThat(MCproblem.get()).isNull();assertThat(MCstore.MCtemplates()).hasSize(1);assertThat(MCdata.MChistory().get(0).MCtemplateId()).isEqualTo(MCtemplate.MCid());
                MCproblem=MCanswerDialog(ButtonType.YES,MCpane->{assertThat(MCpane.getContentText()).contains("Carta","Historial");assertThat(MCstore.MCtemplates()).hasSize(1);});
                MCinvoke(MCwindow,"MCremoveLibraryTemplate");assertThat(MCproblem.get()).isNull();assertThat(MCstore.MCtemplates()).isEmpty();assertThat(MCdata.MChistory()).hasSize(1);assertThat(MCdata.MChistory().get(0).MCtemplateId()).isNull();assertThat(MCdata.MChistory().get(0).MCdocx()).containsExactly(MCtemplate.MCedited());
            }finally{MCstage.close();}return null;
        });
    }

    @Test void MCvariableWarningLoadsTheFirstActualAffectedTemplateAndPaletteHeaderCanExpandAgain()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCunrelated=MCtemplate(MCstore,"Afectada","Sin variables"),MCaffected=MCtemplate(MCstore,"Afectada","Con {{nombre}}"),MCsecond=MCtemplate(MCstore,"Otra","{{nombre}}");
        MCDefinition MCdefinition=MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto",""));MCstore.MCbindDefinition(MCaffected.MCid(),MCdefinition.MCid(),false,1);MCstore.MCbindDefinition(MCsecond.MCid(),MCdefinition.MCid(),false,1);
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCunrelated);return MCcreated;});
        try{
            MCfx(()->{
                MCinvoke(MCwindow,"MCshowDefinitions");ListView<MCDefinition> MCvariables=MCvalue(MCwindow,"MCdefinitionList");MCvariables.getSelectionModel().selectFirst();AtomicReference<Throwable> MCproblem=new AtomicReference<>();
                Platform.runLater(()->{DialogPane MCpane=MCdialogPane();try{assertThat(MCpane.getContentText()).contains("Afectada");ButtonType MCopen=MCpane.getButtonTypes().stream().filter(MCb->MCb.getText().equals("Abrir editor")).findFirst().orElseThrow();((Button)MCpane.lookupButton(MCopen)).fire();}catch(Throwable MCe){MCproblem.set(MCe);((Button)MCpane.lookupButton(ButtonType.CANCEL)).fire();}});
                MCinvoke(MCwindow,"MCdeleteDefinition");assertThat(MCproblem.get()).isNull();assertThat(((MCTemplate)MCvalue(MCwindow,"MCcurrentTemplate")).MCid()).isEqualTo(MCaffected.MCid());assertThat(((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCtemplateChoice")).getValue().MCid()).isEqualTo(MCaffected.MCid());
                assertThat(((ToggleButton)((ToggleGroup)MCvalue(MCwindow,"MCmenu")).getSelectedToggle()).getText()).isEqualTo("Editor de plantillas");return null;
            });
            MCawaitEditor(MCwindow);
            MCfx(()->{
                assertThat(MCjs(MCwindow,"document.getElementById('editor').textContent").toString()).contains("nombre");VBox MCpanel=MCvalue(MCwindow,"MCpalettePanel");Button MCtoggle=MCvalue(MCwindow,"MCpaletteToggle");assertThat(MCtoggle.getParent().getParent()).isSameAs(MCpanel);
                double MCexpanded=MCpanel.getPrefWidth();MCtoggle.fire();assertThat(MCpanel.isVisible()).isTrue();assertThat(MCtoggle.isVisible()).isTrue();assertThat(MCpanel.getPrefWidth()).isLessThan(MCexpanded);MCtoggle.fire();assertThat(MCpanel.getPrefWidth()).isEqualTo(MCexpanded);return null;
            });
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCpreviewOpenAndPrintAllowAllRequiredFieldsEmptyOrOnlySomeFilled()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCtemplate=MCtemplate(MCstore,"Parcial","Nombre {{nombre}}; DNI {{dni}}; Total {{total}}; Fecha {{fecha}}; {{sin_definicion}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        for(String MCkey:List.of("nombre","dni","total","fecha"))MCstore.MCsaveVariable(new MCVariable(0,MCtemplate.MCid(),MCkey,MCkey,switch(MCkey){case "dni"->"DNI";case "total"->"Número decimal";case "fecha"->"Fecha";default->"Texto corto";},"",true,1));
        List<Path> MCpaths=new ArrayList<>();MCStudioWindow.MCDocumentActions MCactions=new MCStudioWindow.MCDocumentActions(){public void MCopen(Path MCpath){MCpaths.add(MCpath);}public void MCprint(Path MCpath){MCpaths.add(MCpath);}};
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore,null,MCactions);MCstage.setScene(MCscene(MCwindow));
            try{
                MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().selectFirst();MCinvoke(MCwindow,"MCbuildDynamicForm");Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");((DatePicker)MCfields.get("fecha")).setValue(null);
                MCinvoke(MCwindow,"MCmakePreview");byte[] MCempty=MCvalue(MCwindow,"MCgeneratedBytes");assertThat(MCempty).isNotEmpty();try(XWPFDocument MCdoc=MCDocumentEngine.MCopen(MCempty)){assertThat(MCdoc.getParagraphs().get(0).getText()).isEqualTo("Nombre ; DNI ; Total ; Fecha ; ");assertThat(MCDocumentEngine.MCmarkers(MCdoc)).isEmpty();}
                MCinvoke(MCwindow,"MCopenGeneratedInWord");assertThat(MCpaths).hasSize(1);((TextField)MCfields.get("nombre")).setText("Ana");MCinvoke(MCwindow,"MCmakePreview");byte[] MCpartial=MCvalue(MCwindow,"MCgeneratedBytes");try(XWPFDocument MCdoc=MCDocumentEngine.MCopen(MCpartial)){assertThat(MCdoc.getParagraphs().get(0).getText()).contains("Nombre Ana; DNI ; Total ; Fecha ;");}
                MCinvoke(MCwindow,"MCprintGenerated");assertThat(MCpaths).hasSize(2);assertThat(Files.readAllBytes(MCpaths.get(1))).startsWith("%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }finally{MCstage.close();for(Path MCpath:MCpaths)Files.deleteIfExists(MCpath);}return null;
        });
    }

    @Test void MCwebEditorMovesChipsWithoutDuplicatesCoalescesGuideAndDeletesOnlyRightClickedOccurrence()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);byte[] MCbytes;
        try(XWPFDocument MCdocument=new XWPFDocument()){
            MCdocument.createParagraph().createRun().setText("{{nombre}}");XWPFParagraph MCuntouched=MCdocument.createParagraph();MCuntouched.setStyle("Heading1");MCuntouched.createRun().setText("Intacto");MCdocument.createParagraph().createRun().setText("Otra {{nombre}}");MCdocument.createTable(1,1).getRow(0).getCell(0).setText("Destino");MCbytes=MCDocumentEngine.MCbytes(MCdocument);
        }
        MCTemplate MCtemplate=MCstore.MCsaveTemplate(new MCTemplate(0,"Arrastre",MCbytes,MCbytes));MCDefinition MCname=MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto","")),MCfresh=MCstore.MCsaveDefinition(new MCDefinition(0,"nuevo","Nuevo","Texto corto",""));MCstore.MCbindDefinition(MCtemplate.MCid(),MCname.MCid(),false,1);
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{
            MCawaitEditor(MCwindow);
            long MClayoutDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(MCfx(()->((StackPane)MCvalue(MCwindow,"MCworkspace")).getChildren().get(0).getOpacity())<.99&&System.nanoTime()<MClayoutDeadline)Thread.sleep(25);
            MCfx(()->{MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();MCinvoke(MCwindow,"MCsetEditorZoom",new Class<?>[]{double.class},1.0);return null;});
            MCfx(()->{
                MCjs(MCwindow,"window.realBridge=window.MCjavaBridge;window.bridgeCalls=0;window.MCjavaBridge={MCmarkDirty:function(){bridgeCalls++;realBridge.MCmarkDirty()},MCbindDroppedDefinition:function(id,key){bridgeCalls++;return realBridge.MCbindDroppedDefinition(id,key)},MCpageMoved:function(){},MCtableSelected:function(){},MCimageSelected:function(){}};window.rafCalls=0;window.realRaf=window.requestAnimationFrame;window.requestAnimationFrame=function(f){rafCalls++;return realRaf.call(window,f)};");
                MCjs(MCwindow,"window.transfer={types:['text/plain'],value:'',setData:function(type,value){this.value=value},getData:function(){return this.value}};window.dragEvent=function(type,target){var e=new Event(type,{bubbles:true,cancelable:true});Object.defineProperty(e,'dataTransfer',{value:transfer});Object.defineProperty(e,'clientX',{value:dropX});Object.defineProperty(e,'clientY',{value:dropY});target.dispatchEvent(e)};window.target=document.querySelector('#editor td p');target.scrollIntoView({block:'center'});var text=target.querySelector('span').firstChild;var r=document.createRange();r.setStart(text,text.length);r.collapse(true);var box=r.getBoundingClientRect();window.dropX=box.left+1;window.dropY=box.top+box.height/2;dragEvent('dragstart',document.querySelector('#editor .variable'));for(var i=0;i<50;i++)dragEvent('dragover',target);");
                assertThat(((Number)MCjs(MCwindow,"rafCalls")).intValue()).isEqualTo(1);assertThat(((Number)MCjs(MCwindow,"bridgeCalls")).intValue()).isZero();return null;
            });
            MCawaitJs(MCwindow,"document.getElementById('drop-caret').style.display==='block'");
            MCfx(()->{
                assertThat(MCjs(MCwindow,"document.getElementById('drop-caret').style.transform").toString()).startsWith("translate3d(");MCjs(MCwindow,"dragEvent('drop',target)");
                assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor .variable').length")).intValue()).isEqualTo(2);assertThat(((Number)MCjs(MCwindow,"document.querySelector('#editor td p').querySelectorAll('.variable').length")).intValue()).isEqualTo(1);assertThat(((Number)MCjs(MCwindow,"document.querySelector('#editor p').querySelectorAll('span').length")).intValue()).isZero();
                MCjs(MCwindow,"window.MCstudio.MChtml()");assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor [data-changed]').length")).intValue()).isEqualTo(2);assertThat(MCjs(MCwindow,"document.querySelector('#editor table').hasAttribute('data-changed')")).isEqualTo(false);
                MCjs(MCwindow,"window.chip=document.querySelector('#editor td .variable');window.rightClick=function(){return chip.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:dropX,clientY:dropY}))};");
                assertThat(MCjs(MCwindow,"rightClick()")).isEqualTo(false);assertThat(MCjs(MCwindow,"document.querySelector('#variable-menu button').textContent").toString()).isEqualTo("Borrar variable de esta plantilla");
                MCjs(MCwindow,"document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))");assertThat(MCjs(MCwindow,"document.getElementById('variable-menu').style.display")).isEqualTo("none");
                MCjs(MCwindow,"rightClick();document.body.dispatchEvent(new MouseEvent('mousedown',{bubbles:true}))");assertThat(MCjs(MCwindow,"document.getElementById('variable-menu').style.display")).isEqualTo("none");
                MCjs(MCwindow,"rightClick();window.dispatchEvent(new Event('scroll'))");assertThat(MCjs(MCwindow,"document.getElementById('variable-menu').style.display")).isEqualTo("none");
                MCjs(MCwindow,"rightClick();document.querySelector('#variable-menu button').click()");assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor .variable').length")).intValue()).isEqualTo(1);assertThat(MCjs(MCwindow,"document.querySelector('#editor td').textContent").toString()).isEqualTo("Destino");
                MCjs(MCwindow,"transfer.value='definition:"+MCfresh.MCid()+":"+MCfresh.MCkey()+"';dragEvent('drop',target)");assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor .variable[data-key=nuevo]').length")).intValue()).isEqualTo(1);assertThat(MCstore.MCvariables(MCtemplate.MCid())).extracting(MCVariable::MCkey).contains("nuevo");
                MCjs(MCwindow,"window.MCstudio.MCshowDrop(dropX,dropY);document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));window.MCjavaBridge=window.realBridge;");assertThat(MCjs(MCwindow,"document.getElementById('drop-caret').style.display")).isEqualTo("none");
                XWPFDocument MCoriginal=MCvalue(MCwindow,"MCdocument");String MCintact=MCoriginal.getParagraphs().get(1).getCTP().xmlText();MCinvoke(MCwindow,"MCsyncEditor");XWPFDocument MCresult=MCvalue(MCwindow,"MCdocument");assertThat(MCresult.getParagraphs().get(1).getCTP().xmlText()).isEqualTo(MCintact);assertThat(MCresult.getTables().get(0).getText()).contains("{{nuevo}}").doesNotContain("{{nombre}}");assertThat(MCresult.getParagraphs().get(2).getText()).contains("{{nombre}}");return null;
            });
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCpointerDragMovesTheSameChipCancelsWithEscapeAndKeepsTheGuideCompact()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);byte[] MCbytes;
        try(XWPFDocument MCdocument=new XWPFDocument()){
            MCdocument.createParagraph().createRun().setText("{{nombre}}");MCdocument.createParagraph().createRun().setText("Destino");XWPFParagraph MCuntouched=MCdocument.createParagraph();MCuntouched.setStyle("Heading1");MCuntouched.createRun().setText("Intacto");MCbytes=MCDocumentEngine.MCbytes(MCdocument);
        }
        MCTemplate MCtemplate=MCstore.MCsaveTemplate(new MCTemplate(0,"Puntero",MCbytes,MCbytes));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{
            MCawaitEditor(MCwindow);
            MCfx(()->{
                MCjs(MCwindow,"window.MCstudio.MCzoom(1);window.realBridge=MCjavaBridge;window.bridgeCalls=0;window.MCjavaBridge={MCmarkDirty:function(){bridgeCalls++;realBridge.MCmarkDirty()},MCpageMoved:function(){},MCtableSelected:function(){},MCimageSelected:function(){}};window.chip=document.querySelector('#editor .variable');window.source=chip.closest('p');window.target=document.querySelectorAll('#editor p')[1];target.scrollIntoView({block:'center'});window.mouse=function(type,node,x,y){return node.dispatchEvent(new MouseEvent(type,{bubbles:true,cancelable:true,button:0,buttons:type==='mouseup'?0:1,clientX:x,clientY:y}))};window.start=function(){var box=chip.getBoundingClientRect();window.startX=box.left+box.width/2;window.startY=box.top+box.height/2;return mouse('mousedown',chip,startX,startY)};var text=target.querySelector('span').firstChild,r=document.createRange();r.setStart(text,2);r.collapse(true);var box=r.getBoundingClientRect();window.dropX=box.left;window.dropY=box.top+box.height/2;");
                assertThat(MCjs(MCwindow,"start()")).isEqualTo(false);MCjs(MCwindow,"mouse('mousemove',document,startX+3,startY)");assertThat(MCjs(MCwindow,"document.getElementById('variable-ghost').style.display")).isNotEqualTo("block");
                assertThat(MCjs(MCwindow,"chip.dispatchEvent(new Event('dragstart',{bubbles:true,cancelable:true}))")).isEqualTo(false);
                MCjs(MCwindow,"window.rafCalls=0;window.realRaf=requestAnimationFrame;window.requestAnimationFrame=function(f){rafCalls++;return realRaf.call(window,f)};for(var i=0;i<50;i++)mouse('mousemove',document,dropX,dropY)");
                assertThat(((Number)MCjs(MCwindow,"rafCalls")).intValue()).isEqualTo(1);assertThat(((Number)MCjs(MCwindow,"bridgeCalls")).intValue()).isZero();assertThat(MCjs(MCwindow,"getComputedStyle(chip).opacity")).isEqualTo("0.35");return null;
            });
            MCawaitJs(MCwindow,"document.getElementById('drop-caret').style.display==='block'");
            MCfx(()->{
                assertThat(((Number)MCjs(MCwindow,"document.getElementById('drop-caret').getBoundingClientRect().width")).doubleValue()).isEqualTo(2);assertThat(((Number)MCjs(MCwindow,"document.getElementById('drop-caret').getBoundingClientRect().height")).doubleValue()).isBetween(8.0,35.0);assertThat(MCjs(MCwindow,"document.getElementById('variable-ghost').style.transform").toString()).startsWith("translate3d(");
                MCjs(MCwindow,"document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true,cancelable:true}));mouse('mouseup',document,dropX,dropY)");
                assertThat(MCjs(MCwindow,"chip.closest('p')===source")).isEqualTo(true);assertThat(MCjs(MCwindow,"getComputedStyle(chip).opacity")).isEqualTo("1");assertThat(MCjs(MCwindow,"document.getElementById('variable-ghost').style.display")).isEqualTo("none");assertThat(((Number)MCjs(MCwindow,"bridgeCalls")).intValue()).isZero();assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('[data-changed]').length")).intValue()).isZero();
                MCjs(MCwindow,"start();mouse('mousemove',document,dropX,dropY);mouse('mouseup',document,dropX,dropY)");
                assertThat(MCjs(MCwindow,"target.querySelector('.variable')===chip")).isEqualTo(true);assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor .variable').length")).intValue()).isEqualTo(1);assertThat(MCjs(MCwindow,"source.querySelector('span')===null")).isEqualTo(true);assertThat(((Number)MCjs(MCwindow,"bridgeCalls")).intValue()).isEqualTo(1);assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor [data-changed]').length")).intValue()).isEqualTo(2);assertThat(MCjs(MCwindow,"document.getElementById('drop-caret').style.display")).isEqualTo("none");
                assertThat(MCjs(MCwindow,"chip.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,button:2,clientX:dropX,clientY:dropY}))")).isEqualTo(false);assertThat(MCjs(MCwindow,"document.getElementById('variable-menu').style.display")).isEqualTo("block");
                MCjs(MCwindow,"document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));window.MCjavaBridge=realBridge");XWPFDocument MCdocument=MCvalue(MCwindow,"MCdocument");String MCintact=MCdocument.getParagraphs().get(2).getCTP().xmlText();MCinvoke(MCwindow,"MCsyncEditor");XWPFDocument MCresult=MCvalue(MCwindow,"MCdocument");assertThat(MCresult.getParagraphs().get(0).getText()).isBlank();assertThat(MCresult.getParagraphs().get(1).getText()).isEqualTo("De{{nombre}}stino");assertThat(MCresult.getParagraphs().get(2).getCTP().xmlText()).isEqualTo(MCintact);return null;
            });
            MCfx(()->{MCjs(MCwindow,"window.empty=document.createElement('p');empty.style.height='600px';document.getElementById('editor').appendChild(empty);window.realCaret=document.caretRangeFromPoint;document.caretRangeFromPoint=function(){var r=document.createRange();r.setStart(empty,0);r.collapse(true);return r};window.MCstudio.MCshowDrop(dropX,dropY)");return null;});
            MCawaitJs(MCwindow,"document.getElementById('drop-caret').style.display==='block'");
            MCfx(()->{assertThat(((Number)MCjs(MCwindow,"document.getElementById('drop-caret').getBoundingClientRect().height")).doubleValue()).isBetween(8.0,35.0);MCjs(MCwindow,"empty.remove();document.caretRangeFromPoint=realCaret;window.MCstudio.MChideDrop()");return null;});
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCribbonKeepsThreeCompactTabsWithFeatherIconsAndDescriptiveTooltipsInBothThemes()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCtemplate=MCtemplate(MCstore,"Cinta","Texto de prueba");
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{
            MCawaitEditor(MCwindow);
            long MCvisibleDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(MCfx(()->((StackPane)MCvalue(MCwindow,"MCworkspace")).getChildren().get(0).getOpacity())<.99&&System.nanoTime()<MCvisibleDeadline)Thread.sleep(25);
            MCfx(()->{
                TabPane MCribbon=(TabPane)MCwindow.MCroot().lookup(".editor-ribbon");assertThat(MCribbon.getTabs()).extracting(Tab::getText).containsExactly("Inicio","Insertar","Vista");assertThat(((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCtemplateChoice")).getParent()).isNotNull();assertThat(((Label)MCvalue(MCwindow,"MCeditorSaveStatus")).getText()).isEqualTo("Guardado");
                for(boolean MCdark:List.of(false,true)){
                    Application.setUserAgentStylesheet(MCdark?new PrimerDark().getUserAgentStylesheet():new PrimerLight().getUserAgentStylesheet());
                    for(Tab MCtab:MCribbon.getTabs()){
                        MCribbon.getSelectionModel().select(MCtab);MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();assertThat(MCtab.getStyleClass()).contains("ribbon-tab");assertThat(MCtab.getTooltip().getText()).contains(" — ");assertThat(MCribbon.getHeight()).isLessThanOrEqualTo(100);
                        javafx.scene.Parent MCrow=(javafx.scene.Parent)((ScrollPane)MCtab.getContent()).getContent();assertThat(MCrow.lookupAll(".ribbon-group")).isNotEmpty();assertThat(MCrow.lookupAll(".ribbon-sep")).isNotEmpty();
                        for(Node MCnode:MCrow.lookupAll(".ribbon-btn")){
                            Control MCcontrol=(Control)MCnode;assertThat(MCcontrol.getTooltip()).as(MCcontrol.getAccessibleText()).isNotNull();assertThat(MCcontrol.getTooltip().getText()).contains(" — ");assertThat(MCcontrol.getHeight()).isLessThanOrEqualTo(32);
                            if(MCcontrol instanceof ButtonBase MCbutton)assertThat(MCbutton.getGraphic()).isInstanceOf(org.kordamp.ikonli.javafx.FontIcon.class);
                            if(MCcontrol instanceof ComboBox<?> MCchoice)assertThat(MCchoice.getButtonCell().getPadding().getTop()+MCchoice.getButtonCell().getPadding().getBottom()).isLessThanOrEqualTo(4);
                            if(MCcontrol instanceof MenuButton MCmenu){Label MClabel=(Label)MCmenu.lookup(".label");assertThat(MClabel.getHeight()-MClabel.getPadding().getTop()-MClabel.getPadding().getBottom()).isGreaterThanOrEqualTo(12);}
                            if(MCcontrol instanceof MenuButton MCmenu)for(MenuItem MCitem:MCmenu.getItems()){
                                if(MCitem instanceof CustomMenuItem MCcustom&&MCcustom.getContent() instanceof Label MClabel){assertThat(MClabel.getGraphic()).isInstanceOf(org.kordamp.ikonli.javafx.FontIcon.class);assertThat(((Tooltip)MCitem.getProperties().get("ribbon-tooltip")).getText()).contains(" — ");}
                            }
                        }
                        MCsnapshot(MCwindow,"ribbon-"+MCtab.getText()+(MCdark?"-dark":"-light"));
                    }
                }
                javafx.scene.Parent MCinsert=(javafx.scene.Parent)((ScrollPane)MCribbon.getTabs().get(1).getContent()).getContent();assertThat(MCinsert.lookupAll(".menu-button").stream().filter(MCn->MCn instanceof MenuButton).map(MCn->((MenuButton)MCn).getText()).toList()).contains("Tabla","Imagen","Encabezado","Pie de página");
                ToggleButton MCvariables=MCvalue(MCwindow,"MCvariablesView");Button MCpalette=MCvalue(MCwindow,"MCpaletteToggle");MCvariables.fire();assertThat(MCvariables.isSelected()).isFalse();assertThat(((VBox)MCvalue(MCwindow,"MCpalettePanel")).getPrefWidth()).isEqualTo(68);MCpalette.fire();assertThat(MCvariables.isSelected()).isTrue();
                ((ToggleButton)MCvalue(MCwindow,"MCguidesView")).fire();assertThat(MCjs(MCwindow,"document.getElementById('sheet').classList.contains('page-guides')")).isEqualTo(true);((ToggleButton)MCvalue(MCwindow,"MCrulersView")).fire();assertThat(MCjs(MCwindow,"document.body.classList.contains('hide-rulers')")).isEqualTo(true);
                MCribbon.getSelectionModel().selectFirst();javafx.scene.Parent MChome=(javafx.scene.Parent)((ScrollPane)MCribbon.getTabs().get(0).getContent()).getContent();
                MCjs(MCwindow,"var p=document.querySelector('#editor p'),r=document.createRange();r.selectNodeContents(p);var selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);document.dispatchEvent(new Event('selectionchange'))");
                ComboBox<Integer> MCsize=(ComboBox<Integer>)MChome.lookupAll(".ribbon-btn").stream().filter(MCn->MCn instanceof ComboBox<?> MCc&&MCc.getTooltip().getText().startsWith("Tamaño de fuente")).findFirst().orElseThrow();MCsize.setValue(24);
                ((Button)MChome.lookupAll(".ribbon-btn").stream().filter(MCn->MCn instanceof Button MCb&&MCb.getTooltip().getText().startsWith("Viñetas —")).findFirst().orElseThrow()).fire();assertThat(MCjs(MCwindow,"document.querySelector('#editor p').dataset.list")).isEqualTo("bullet");
                MCjs(MCwindow,"var r=document.createRange();r.selectNodeContents(document.querySelector('#editor p'));r.collapse(false);var selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);document.dispatchEvent(new Event('selectionchange'))");
                ((Button)MCinsert.lookupAll(".ribbon-btn").stream().filter(MCn->MCn instanceof Button MCb&&MCb.getTooltip().getText().startsWith("Línea separadora —")).findFirst().orElseThrow()).fire();assertThat(MCjs(MCwindow,"document.querySelector('#editor [data-rule]')!==null")).isEqualTo(true);
                MCinvoke(MCwindow,"MCsyncEditor");XWPFDocument MCformatted=MCvalue(MCwindow,"MCdocument");assertThat(MCformatted.getParagraphs().get(0).getNumFmt()).isEqualTo("bullet");assertThat(MCformatted.getParagraphs().get(0).getRuns().get(0).getFontSize()).isEqualTo(24);assertThat(MCformatted.getParagraphs().stream().anyMatch(MCp->MCp.getBorderBottom()==org.apache.poi.xwpf.usermodel.Borders.SINGLE)).isTrue();
                MCinvoke(MCwindow,"MCsetEditorZoom",new Class<?>[]{double.class},1.0);assertThat(((Label)MCvalue(MCwindow,"MCzoomPercent")).getText()).isEqualTo("100%");MCinvoke(MCwindow,"MCadjustEditorZoom",new Class<?>[]{double.class},.1);assertThat(((Label)MCvalue(MCwindow,"MCzoomPercent")).getText()).isEqualTo("110%");return null;
            });
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());return null;});}
    }

    @Test void MCwebkitEnterSplitsKeepEarlierParagraphsAndRepeatedEmptyLinesWhenSaved()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);byte[] MCbytes;try(XWPFDocument MCdocument=new XWPFDocument()){MCdocument.createParagraph().createRun().setText("Línea superior");MCdocument.createParagraph().createRun().setText("Arriba abajo");MCdocument.createParagraph().createRun().setText("Última");MCbytes=MCDocumentEngine.MCbytes(MCdocument);}MCTemplate MCtemplate=MCstore.MCsaveTemplate(new MCTemplate(0,"Enter",MCbytes,MCbytes));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{MCawaitEditor(MCwindow);MCfx(()->{
            MCjs(MCwindow,"var editor=document.getElementById('editor');editor.focus();var text=editor.querySelectorAll('p')[1].querySelector('span').firstChild;var r=document.createRange();r.setStart(text,6);r.collapse(true);var s=window.getSelection();s.removeAllRanges();s.addRange(r);editor.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));document.execCommand('insertParagraph');editor.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));document.execCommand('insertParagraph');window.MCstudio.MChtml()");
            assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor [data-new-block]').length")).intValue()).isGreaterThanOrEqualTo(2);assertThat(MCjs(MCwindow,"(function(){var seen={};return Array.from(document.querySelectorAll('#editor [data-block-index]')).every(function(p){var id=p.getAttribute('data-block-index');if(seen[id])return false;seen[id]=true;return true})})()")).isEqualTo(true);
            MCinvoke(MCwindow,"MCsaveTemplate");try(XWPFDocument MCresult=MCDocumentEngine.MCopen(MCstore.MCtemplates().get(0).MCedited())){assertThat(MCresult.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly("Línea superior","Arriba",""," abajo","Última");}return null;
        });MCawaitEditor(MCwindow);MCfx(()->{MCinvoke(MCwindow,"MCsaveTemplate");try(XWPFDocument MCresult=MCDocumentEngine.MCopen(MCstore.MCtemplates().get(0).MCedited())){assertThat(MCresult.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly("Línea superior","Arriba",""," abajo","Última");}return null;});}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCcomplementCardsClientExtrasAndGeneratorCompleteAndLearnWithoutDocuments()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCDefinition MCname=MCstore.MCsaveDefinition(new MCDefinition(0,"Dirigido","Dirigido","Texto","")),MCrole=MCstore.MCsaveDefinition(new MCDefinition(0,"Cargo","Cargo","Texto","")),MCobject=MCstore.MCsaveDefinition(new MCDefinition(0,"objeto","Objeto","Texto","")),MCprice=MCstore.MCsaveDefinition(new MCDefinition(0,"precio","Precio","Texto",""));
        MCTemplate MCtemplate=MCtemplate(MCstore,"Complementos","{{Dirigido}} {{Cargo}} {{objeto}} {{precio}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));MCTemplate MCsingle=MCtemplate(MCstore,"Solo objeto","{{objeto}}");MCstore.MCsetTemplateGroups(MCsingle.MCid(),List.of(MCgroup.MCid()));for(MCDefinition MCd:List.of(MCname,MCrole,MCobject,MCprice))MCstore.MCbindDefinition(MCtemplate.MCid(),MCd.MCid(),false,(int)MCd.MCid());
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();return MCcreated;});
        try{MCfx(()->{
            MCinvoke(MCwindow,"MCshowDefinitions");((ListView<MCDefinition>)MCvalue(MCwindow,"MCdefinitionList")).getSelectionModel().select(MCname);((RadioButton)MCvalue(MCwindow,"MCcomplementScope")).fire();((ComboBox<MCDefinition>)MCvalue(MCwindow,"MCcomplementChoice")).getSelectionModel().select(MCrole);assertThat(((CheckBox)MCvalue(MCwindow,"MCcomplementBoth")).isSelected()).isTrue();MCinvoke(MCwindow,"MClinkComplement");MCstore.MCsaveComplement(MCobject.MCid(),MCprice.MCid(),true);
            MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();BorderPane MCpage=MCvalue(MCwindow,"MCdefinitionsPage");assertThat(MCpage.lookupAll(".binding-card")).hasSize(4);Node MCapi=((VBox)MCvalue(MCwindow,"MCdefinitionApiOptions")).getParent();Node MCcomplement=((VBox)MCvalue(MCwindow,"MCcomplementLinks")).getParent();assertThat(MCapi.getParent()).isSameAs(MCcomplement.getParent());assertThat(MCapi.getParent()).isInstanceOf(VBox.class);assertThat(MCapi.isManaged()).isFalse();assertThat(MCcomplement.isManaged()).isTrue();MCsnapshotConfigured(MCwindow,"complementos-variables");
            MCinvoke(MCwindow,"MCshowContacts");MCinvoke(MCwindow,"MCnewContact");((TextField)MCvalue(MCwindow,"MCcontactGiven")).setText("Luisito");((ComboBox<MCDefinition>)MCvalue(MCwindow,"MCcontactExtraChoice")).getSelectionModel().select(MCrole);((TextField)MCvalue(MCwindow,"MCcontactExtraValue")).setText("Presidente");MCinvoke(MCwindow,"MCwriteContactExtra",new Class<?>[]{String.class,String.class,boolean.class},"Cargo","Presidente",false);MCinvoke(MCwindow,"MCsaveContact");assertThat(MCdata.MCcontacts()).hasSize(1);assertThat(MCdata.MCcontacts().get(0).MCnumber()).isEmpty();assertThat(((TableView<?>)MCvalue(MCwindow,"MCcontactVariableTable")).getItems()).hasSize(1);
            MCinvoke(MCwindow,"MCwriteContactExtra",new Class<?>[]{String.class,String.class,boolean.class},"Asociacion","Los Pinos",false);assertThat(MCdata.MCcontacts().get(0).MCextrasJson()).contains("Los Pinos");MCsnapshotConfigured(MCwindow,"complementos-clientes");
            MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().select(MCtemplate);MCinvoke(MCwindow,"MCbuildDynamicForm");Map<String,Control> MCinputs=MCvalue(MCwindow,"MCinputs");TextField MCsource=(TextField)MCinputs.get("Dirigido");MCsource.setText("Luisito");MCsource.fireEvent(new javafx.event.ActionEvent());assertThat(((TextField)MCinputs.get("Cargo")).getText()).isEqualTo("Presidente");
            ((TextField)MCinputs.get("Cargo")).setText("Secretario");MCsource.fireEvent(new javafx.event.ActionEvent());assertThat(((TextField)MCinputs.get("Cargo")).getText()).isEqualTo("Secretario");((TextField)MCinputs.get("objeto")).setText("Silla");((TextField)MCinputs.get("precio")).setText("120.00");MCinvoke(MCwindow,"MCmakePreview");assertThat(((byte[])MCvalue(MCwindow,"MCgeneratedBytes"))).isNotEmpty();assertThat(MCdata.MCcontacts().get(0).MCextrasJson()).contains("Secretario","Los Pinos");MCsnapshotConfigured(MCwindow,"complementos-generacion");
            MCinvoke(MCwindow,"MCbuildDynamicForm");MCinputs=MCvalue(MCwindow,"MCinputs");((TextField)MCinputs.get("Cargo")).setText("Secretario");((TextField)MCinputs.get("Cargo")).fireEvent(new javafx.event.ActionEvent());assertThat(((TextField)MCinputs.get("Dirigido")).getText()).isEqualTo("Luisito");((TextField)MCinputs.get("precio")).setText("120.00");((TextField)MCinputs.get("precio")).fireEvent(new javafx.event.ActionEvent());assertThat(((TextField)MCinputs.get("objeto")).getText()).isEqualTo("Silla");
            ((TextField)MCinputs.get("objeto")).clear();((TextField)MCinputs.get("precio")).clear();((TextField)MCinputs.get("objeto")).setText("Si");((TextField)MCinputs.get("objeto")).requestFocus();return null;
        });
        MCfx(()->{Map<String,Control> MCinputs=MCvalue(MCwindow,"MCinputs");TextField MCfield=(TextField)MCinputs.get("objeto");Map<String,ContextMenu> MCmenus=MCvalue(MCwindow,"MCcomplementMenus");MCinvoke(MCwindow,"MCshowComplementSuggestions",new Class<?>[]{String.class,TextInputControl.class,ContextMenu.class},"objeto",MCfield,MCmenus.get("objeto"));assertThat(MCmenus.get("objeto").getItems()).hasSize(1);assertThat(MCmenus.get("objeto").getItems().get(0).getText()).contains("Silla","Precio","120.00");MCmenus.get("objeto").getItems().get(0).fire();assertThat(MCfield.getText()).isEqualTo("Silla");assertThat(((TextField)MCinputs.get("precio")).getText()).isEqualTo("120.00");
            MCstore.MCsaveComplement(MCobject.MCid(),MCprice.MCid(),false);MCinvoke(MCwindow,"MCbuildDynamicForm");MCinputs=MCvalue(MCwindow,"MCinputs");((TextField)MCinputs.get("precio")).setText("120.00");((TextField)MCinputs.get("precio")).fireEvent(new javafx.event.ActionEvent());assertThat(((TextField)MCinputs.get("objeto")).getText()).isEmpty();
            ((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().select(MCsingle);Map<String,Control> MConly=MCvalue(MCwindow,"MCinputs");assertThat(MConly.keySet()).containsExactly("objeto");assertThat(((Map<?,?>)MCvalue(MCwindow,"MCcomplementTargets"))).isEmpty();((TextField)MConly.get("objeto")).setText("Silla");MCinvoke(MCwindow,"MCmakePreview");assertThat(((byte[])MCvalue(MCwindow,"MCgeneratedBytes"))).isNotEmpty();return null;});
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCgeneratorSeparatesIndependentFieldsAndOrdersClientCardsByDescendingFieldCount()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);
        MCDefinition MCdni=MCstore.MCsaveDefinition(new MCDefinition(0,"DNI","DNI","DNI","")),MCname=MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto","")),MCaddress=MCstore.MCsaveDefinition(new MCDefinition(0,"Direccion","Dirección","Texto corto",""));
        String MCannual="Año institucional",MCphrase="Frase del documento";
        MCDefinition MCyear=MCstore.MCsaveDefinition(new MCDefinition(0,"Nombre_Anio","Nombre del año","Texto corto",MCannual,false,"dd/MM/yyyy",false));
        MCDefinition MCglobal=MCstore.MCsaveDefinition(new MCDefinition(0,"Frase","Frase","Texto corto",MCphrase,false,"dd/MM/yyyy",false));
        MCdata.MCsaveApiBinding(new MCApiBinding(MCdni.MCid(),"DNI","field:numero"));MCdata.MCsaveApiBinding(new MCApiBinding(MCname.MCid(),"DNI","field:nombre_completo"));MCdata.MCsaveApiBinding(new MCApiBinding(MCaddress.MCid(),"DNI","field:direccion"));
        MCTemplate MCtemplate=MCtemplate(MCstore,"Tarjetas","{{Persona_1.Nombre_Anio}} {{Persona_1.DNI}} {{Persona_1.nombre}} {{Frase}} {{Persona_2.DNI}} {{Persona_2.nombre}} {{Persona_2.Direccion}}");
        MCstore.MCbindDefinition(MCtemplate.MCid(),MCyear.MCid(),"Persona_1.Nombre_Anio",false,1);MCdata.MCsaveApiBinding(new MCApiBinding(MCyear.MCid(),"DNI","field:nombre_completo"));
        MCstore.MCaddPersona(MCtemplate.MCid(),"Dirigido");MCstore.MCaddPersona(MCtemplate.MCid(),"Solicitante");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        MCdata.MCsaveContactBinding(new MCContactBinding(0,MCtemplate.MCid(),"solicitante","Persona","number","Persona_2.DNI"));
        MCdata.MCsaveContact(new MCContact(0,"Persona","Ana","Pérez","DNI","11111111","Lima","","{}"));MCdata.MCsaveContact(new MCContact(0,"Persona","Luis","Ruiz","DNI","22222222","Cusco","","{}"));
        MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));MCstage.show();try{
            MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().select(MCtemplate);MCinvoke(MCwindow,"MCbuildDynamicForm");
            VBox MCform=MCvalue(MCwindow,"MCgeneratedForm");List<VBox> MCcards=MCform.getChildren().stream().filter(MCn->MCn.getStyleClass().contains("binding-card")).map(MCn->(VBox)MCn).toList();
            assertThat(MCcards).extracting(MCcard->((Label)MCcard.getChildren().get(0)).getText()).containsExactly("Solicitante","Dirigido","Variables independientes");
            assertThat(MCcards).extracting(MCcard->((GridPane)MCcard.getChildren().get(1)).getChildren().size()).containsExactly(3,2,2);
            assertThat(MCcards.get(0).getProperties().get("persona-key")).isEqualTo("Persona_2");assertThat(MCcards.get(1).getProperties().get("persona-key")).isEqualTo("Persona_1");assertThat(MCcards.get(2).getProperties()).doesNotContainKey("persona-key");
            assertThat(MCform.getChildren().get(MCform.getChildren().size()-1)).isSameAs(MCcards.get(2));
            Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");for(String MCkey:List.of("Persona_2.DNI","Persona_2.nombre","Persona_2.Direccion"))assertThat(MCformCard(MCfields.get(MCkey))).isSameAs(MCcards.get(0));for(String MCkey:List.of("Persona_1.DNI","Persona_1.nombre"))assertThat(MCformCard(MCfields.get(MCkey))).isSameAs(MCcards.get(1));for(String MCkey:List.of("Nombre_Anio","Frase"))assertThat(MCformCard(MCfields.get(MCkey))).isSameAs(MCcards.get(2));
            assertThat(MCbuttonLabels(MCcards.get(0))).containsExactly("Consultar API");assertThat(MCbuttonLabels(MCcards.get(1))).containsExactly("Consultar API");assertThat(MCbuttonLabels(MCcards.get(2))).isEmpty();assertThat(((TextField)MCfields.get("Nombre_Anio")).getText()).isEqualTo(MCannual);
            ((TextField)MCfields.get("Persona_2.DNI")).setText("11111111");assertThat(((TextField)MCfields.get("Persona_2.nombre")).getText()).isEqualTo("Ana Pérez");assertThat(((TextField)MCfields.get("Persona_2.Direccion")).getText()).isEqualTo("Lima");assertThat(((TextField)MCfields.get("Persona_1.nombre")).getText()).isEmpty();
            ((TextField)MCfields.get("Persona_1.DNI")).setText("22222222");assertThat(((TextField)MCfields.get("Persona_1.nombre")).getText()).isEqualTo("Luis Ruiz");
            for(VBox MCcard:MCcards.subList(0,2))((Button)MCcard.lookupAll(".button").stream().filter(MCn->MCn instanceof Button MCb&&MCb.getText().equals("Consultar API")).findFirst().orElseThrow()).fire();
            Map<String,String> MCvalues=Map.of("nombre_completo","Ana API","direccion","Tacna");MCLookupRouter.MCResult MCresult=new MCLookupRouter.MCResult("DNI","11111111","Prueba",MCvalues,MCvalues.keySet(),Set.of(),MCLookupRouter.MCStatus.SUCCESS,"",MCvalues);MCinvoke(MCwindow,"MCapplyApiBindings",new Class<?>[]{long.class,String.class,MCLookupRouter.MCResult.class},MCtemplate.MCid(),"Persona_2.DNI",MCresult);
            assertThat(((TextField)MCfields.get("Persona_2.nombre")).getText()).isEqualTo("Ana API");assertThat(((TextField)MCfields.get("Persona_1.nombre")).getText()).isEqualTo("Luis Ruiz");assertThat(((TextField)MCfields.get("Nombre_Anio")).getText()).isEqualTo(MCannual);assertThat(((TextField)MCfields.get("Frase")).getText()).isEqualTo(MCphrase);
            ((TextField)MCfields.get("Persona_1.nombre")).setText("Luis editado");MCinvoke(MCwindow,"MCmakePreview");assertThat((byte[])MCvalue(MCwindow,"MCgeneratedBytes")).isNotEmpty();assertThat(MCdata.MCcontacts()).hasSize(2);
            MCContact MCapplicant=MCdata.MCmatchingContact("Persona","DNI","11111111"),MCrecipient=MCdata.MCmatchingContact("Persona","DNI","22222222");assertThat(MCapplicant.MCgiven()).isEqualTo("Ana API");assertThat(MCapplicant.MCaddress()).isEqualTo("Tacna");assertThat(MCrecipient.MCgiven()).isEqualTo("Luis editado");for(MCContact MCcontact:MCdata.MCcontacts())assertThat(MCcontact.MCextrasJson()).doesNotContain("Nombre_Anio","Frase",MCannual,MCphrase);
        }finally{((Map<String,javafx.animation.PauseTransition>)MCvalue(MCwindow,"MClookupDelays")).values().forEach(javafx.animation.PauseTransition::stop);MCstage.close();}return null;});
    }

    @Test void MCparticipantsIsolateLocalApiComplementsContactsAndFormattedCurrentDates()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCDefinition MCdni=MCstore.MCsaveDefinition(new MCDefinition(0,"DNI","DNI","Mixto","")),MCname=MCstore.MCsaveDefinition(new MCDefinition(0,"Nombres_Com","Nombres completos","Texto","")),MCaddress=MCstore.MCsaveDefinition(new MCDefinition(0,"Direccion","Dirección","Texto","")),MCrole=MCstore.MCsaveDefinition(new MCDefinition(0,"Cargo","Cargo","Texto","")),MCdate=MCstore.MCsaveDefinition(new MCDefinition(0,"Fecha","Fecha","Fecha","",true,"EEEE, d 'de' MMMM 'de' yyyy"));
        MCdata.MCsaveApiBinding(new MCApiBinding(MCdni.MCid(),"DNI","field:numero"));MCdata.MCsaveApiBinding(new MCApiBinding(MCname.MCid(),"DNI","field:nombre_completo"));MCdata.MCsaveApiBinding(new MCApiBinding(MCaddress.MCid(),"DNI","field:direccion"));MCstore.MCsaveComplement(MCname.MCid(),MCrole.MCid(),true);
        MCTemplate MCtemplate=MCtemplate(MCstore,"Personas","{{DNI}} {{Fecha}} {{Persona_1.DNI}} {{Persona_1.Nombres_Com}} {{Persona_1.Direccion}} {{Persona_1.Cargo}} {{Persona_1.Fecha}} {{Persona_2.DNI}} {{Persona_2.Nombres_Com}} {{Persona_2.Direccion}} {{Persona_2.Cargo}}");MCstore.MCaddPersona(MCtemplate.MCid(),"Solicitante");MCstore.MCaddPersona(MCtemplate.MCid(),"Dirigido");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        MCdata.MCsaveContact(new MCContact(0,"Persona","Ana","Pérez","DNI","11111111","Lima","","{\"Cargo\":\"Directora\"}"));MCdata.MCsaveContact(new MCContact(0,"Persona","Luis","Ruiz","DNI","22222222","Cusco","","{\"Cargo\":\"Secretario\"}"));MCdata.MCsaveContact(new MCContact(0,"Persona","General","","DNI","33333333","Piura","","{}"));
        MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));MCstage.show();try{
            MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().select(MCtemplate);MCinvoke(MCwindow,"MCbuildDynamicForm");Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");assertThat(((TextField)MCfields.get("Fecha")).getText()).isEqualTo(MCdate.MCcurrentDate());assertThat(((TextField)MCfields.get("Persona_1.Fecha")).getText()).isEqualTo(MCdate.MCcurrentDate());
            VBox MCform=MCvalue(MCwindow,"MCgeneratedForm");assertThat(MCform.getChildren().stream().filter(MCn->MCn.getProperties().containsKey("persona-key")).count()).isEqualTo(3);assertThat(MCform.getChildren().stream().filter(MCn->MCn instanceof VBox).flatMap(MCn->((VBox)MCn).getChildren().stream()).filter(MCn->MCn instanceof Label).map(MCn->((Label)MCn).getText()).toList()).containsExactly("Solicitante","Dirigido","Cliente / Solicitante");
            ((TextField)MCfields.get("Persona_1.DNI")).setText("11111111");assertThat(((TextField)MCfields.get("Persona_1.Nombres_Com")).getText()).isEqualTo("Ana Pérez");assertThat(((TextField)MCfields.get("Persona_1.Direccion")).getText()).isEqualTo("Lima");assertThat(((TextField)MCfields.get("Persona_2.Nombres_Com")).getText()).isEmpty();
            ((TextField)MCfields.get("Persona_2.DNI")).setText("22222222");assertThat(((TextField)MCfields.get("Persona_2.Nombres_Com")).getText()).isEqualTo("Luis Ruiz");((TextField)MCfields.get("DNI")).setText("33333333");assertThat(((TextField)MCfields.get("Persona_1.Nombres_Com")).getText()).isEqualTo("Ana Pérez");assertThat(((TextField)MCfields.get("Persona_2.Nombres_Com")).getText()).isEqualTo("Luis Ruiz");
            ((TextField)MCfields.get("Persona_1.Cargo")).clear();((TextField)MCfields.get("Persona_1.Nombres_Com")).fireEvent(new javafx.event.ActionEvent());assertThat(((TextField)MCfields.get("Persona_1.Cargo")).getText()).isEqualTo("Directora");assertThat(((TextField)MCfields.get("Persona_2.Cargo")).getText()).isEqualTo("Secretario");
            Map<String,String> MCresultValues=Map.of("nombre_completo","Luis Nuevo","direccion","Arequipa");MCLookupRouter.MCResult MCresult=new MCLookupRouter.MCResult("DNI","22222222","Prueba",MCresultValues,MCresultValues.keySet(),Set.of(),MCLookupRouter.MCStatus.SUCCESS,"",MCresultValues);MCinvoke(MCwindow,"MCapplyApiBindings",new Class<?>[]{long.class,String.class,MCLookupRouter.MCResult.class},MCtemplate.MCid(),"Persona_2.DNI",MCresult);assertThat(((TextField)MCfields.get("Persona_2.Nombres_Com")).getText()).isEqualTo("Luis Nuevo");assertThat(((TextField)MCfields.get("Persona_1.Nombres_Com")).getText()).isEqualTo("Ana Pérez");
            ((TextField)MCfields.get("Persona_1.Cargo")).setText("Presidenta");((TextField)MCfields.get("Fecha")).setText("Fecha manual");MCinvoke(MCwindow,"MCmakePreview");byte[] MCgenerated=MCvalue(MCwindow,"MCgeneratedBytes");assertThat(MCgenerated).isNotEmpty();try(XWPFDocument MCoutput=MCDocumentEngine.MCopen(MCgenerated)){assertThat(MCoutput.getParagraphs().get(0).getText()).contains("Fecha manual",MCdate.MCcurrentDate(),"11111111","22222222","Ana Pérez","Luis Nuevo");assertThat(MCDocumentEngine.MCmarkers(MCoutput)).isEmpty();}
            MCContact MCana=MCdata.MCmatchingContact("Persona","DNI","11111111"),MCluis=MCdata.MCmatchingContact("Persona","DNI","22222222");assertThat((MCana.MCgiven()+" "+MCana.MCfamily()).trim()).isEqualTo("Ana Pérez");assertThat((MCluis.MCgiven()+" "+MCluis.MCfamily()).trim()).isEqualTo("Luis Nuevo");assertThat(MCana.MCextrasJson()).contains("Presidenta").doesNotContain("Luis Nuevo","Secretario","22222222");assertThat(MCluis.MCextrasJson()).contains("Secretario","Arequipa").doesNotContain("Ana Pérez","Presidenta","11111111");assertThat(MCdata.MCcontacts()).hasSize(3);MCsnapshotConfigured(MCwindow,"personas-generador");
        }finally{MCstage.close();}return null;});
    }

    @Test void MCeditorPersonContextQualifiesChipsAndAutomaticDateCardPersistsItsSettings()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCDefinition MCdni=MCstore.MCsaveDefinition(new MCDefinition(0,"DNI","DNI","Mixto","")),MCdate=MCstore.MCsaveDefinition(new MCDefinition(0,"Fecha","Fecha","Fecha",""));MCTemplate MCtemplate=MCtemplate(MCstore,"Editor personas","Texto ");MCstore.MCaddPersona(MCtemplate.MCid(),"Solicitante");MCstore.MCaddPersona(MCtemplate.MCid(),"Dirigido");
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{MCawaitEditor(MCwindow);MCfx(()->{
            ComboBox<MCDocumentStore.MCPersona> MCpeople=MCvalue(MCwindow,"MCeditorPersona");assertThat(MCpeople.getItems()).extracting(MCDocumentStore.MCPersona::MCdisplayName).containsExactly("General (sin persona)","Solicitante","Dirigido");MCpeople.getSelectionModel().select(2);((ListView<MCDefinition>)MCvalue(MCwindow,"MCvariableList")).getSelectionModel().select(MCdni);
            MCjs(MCwindow,"var p=document.querySelector('#editor p'),r=document.createRange();r.selectNodeContents(p);r.collapse(false);var selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);document.dispatchEvent(new Event('selectionchange'))");MCinvoke(MCwindow,"MCinsertSelected");assertThat(MCjs(MCwindow,"document.querySelector('#editor .variable').dataset.key")).isEqualTo("Persona_2.DNI");assertThat(MCjs(MCwindow,"document.querySelector('#editor .variable').textContent")).isEqualTo("⟦Dirigido · DNI⟧");
            MCpeople.getSelectionModel().select(1);MCinvoke(MCwindow,"MCinsertSelected");assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor .variable').length")).intValue()).isEqualTo(2);assertThat(MCstore.MCvariables(MCtemplate.MCid())).extracting(MCVariable::MCkey).containsExactly("Persona_2.DNI","Persona_1.DNI");MCinvoke(MCwindow,"MCsaveTemplate");
            AtomicReference<Throwable> MCproblem=MCanswerDialog(ButtonType.OK,MCpane->((TextField)MCpane.lookup(".text-field")).setText("Arrendador"));MCinvoke(MCwindow,"MCaddEditorPersona");assertThat(MCproblem.get()).isNull();assertThat(MCpeople.getValue().MCpersonaKey()).isEqualTo("Persona_3");MCproblem=MCanswerDialog(ButtonType.OK,MCpane->((TextField)MCpane.lookup(".text-field")).setText("Arrendatario"));MCinvoke(MCwindow,"MCrenameEditorPersona");assertThat(MCproblem.get()).isNull();assertThat(MCstore.MCpersonas(MCtemplate.MCid()).get(2).MCdisplayName()).isEqualTo("Arrendatario");
            MCinvoke(MCwindow,"MCshowDefinitions");((ListView<MCDefinition>)MCvalue(MCwindow,"MCdefinitionList")).getSelectionModel().select(MCdate);RadioButton MCautomatic=MCvalue(MCwindow,"MCdateScope");ComboBox<String> MCformat=MCvalue(MCwindow,"MCcurrentDateFormat");assertThat(MCformat.isDisabled()).isTrue();MCautomatic.setSelected(true);MCformat.setValue("d 'de' MMMM 'de' yyyy");assertThat(MCformat.isDisabled()).isFalse();String MCtoday=java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern(MCformat.getValue(),Locale.forLanguageTag("es-PE")));assertThat(((Label)MCvalue(MCwindow,"MCcurrentDatePreview")).getText()).contains(MCtoday);MCinvoke(MCwindow,"MCsaveDefinition");MCDefinition MCsaved=MCstore.MCdefinitions().stream().filter(MCd->MCd.MCid()==MCdate.MCid()).findFirst().orElseThrow();assertThat(MCsaved.MCautoCurrentDate()).isTrue();assertThat(MCsaved.MCcurrentDate()).isEqualTo(MCtoday);MCsnapshotConfigured(MCwindow,"fecha-automatica");return null;
        });MCawaitEditor(MCwindow);MCfx(()->{MCinvoke(MCwindow,"MCshowEditor");MCsnapshotConfigured(MCwindow,"personas-editor");ComboBox<MCDocumentStore.MCPersona> MCpeople=MCvalue(MCwindow,"MCeditorPersona");MCpeople.getSelectionModel().select(MCpeople.getItems().stream().filter(MCp->MCp.MCpersonaKey().equals("Persona_3")).findFirst().orElseThrow());AtomicReference<Throwable> MCproblem=MCanswerDialog(ButtonType.YES,MCpane->{});MCinvoke(MCwindow,"MCremoveEditorPersona");assertThat(MCproblem.get()).isNull();assertThat(MCstore.MCpersonas(MCtemplate.MCid())).hasSize(2);try(XWPFDocument MCsaved=MCDocumentEngine.MCopen(MCstore.MCtemplates().get(0).MCedited())){assertThat(MCDocumentEngine.MCmarkers(MCsaved)).containsExactlyInAnyOrder("Persona_1.DNI","Persona_2.DNI");}return null;});}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }
    @Test void MCgenerationShowsCompleteEditableDocumentFromHeaderToFooterAndResetsOnTemplateChange()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);byte[] MCbytes;
        try(XWPFDocument MCdoc=new XWPFDocument()){
            var MCsection=MCdoc.getDocument().getBody().addNewSectPr();var MCsize=MCsection.addNewPgSz();MCsize.setW(java.math.BigInteger.valueOf(11910));MCsize.setH(java.math.BigInteger.valueOf(16840));var MCmargins=MCsection.addNewPgMar();MCmargins.setLeft(java.math.BigInteger.valueOf(1440));MCmargins.setRight(java.math.BigInteger.valueOf(1080));MCmargins.setTop(java.math.BigInteger.valueOf(1440));MCmargins.setBottom(java.math.BigInteger.valueOf(1440));MCmargins.setHeader(java.math.BigInteger.valueOf(720));MCmargins.setFooter(java.math.BigInteger.valueOf(720));
            var MCheader=MCdoc.createHeader(org.apache.poi.wp.usermodel.HeaderFooterType.DEFAULT).createParagraph();MCheader.setAlignment(org.apache.poi.xwpf.usermodel.ParagraphAlignment.CENTER);MCheader.createRun().setText("MEMBRETE COMPLETO");
            var MCtitle=MCdoc.createParagraph();MCtitle.setAlignment(org.apache.poi.xwpf.usermodel.ParagraphAlignment.CENTER);var MCrun=MCtitle.createRun();MCrun.setText("Estimado {{nombre}}");MCrun.setBold(true);MCrun.setItalic(true);MCrun.setFontSize(20);
            for(int MCi=0;MCi<90;MCi++){var MCparagraph=MCdoc.createParagraph();MCparagraph.setAlignment(org.apache.poi.xwpf.usermodel.ParagraphAlignment.BOTH);MCparagraph.createRun().setText("Párrafo "+MCi+". "+"Texto continuo para verificar que cada página conserve su contenido. ".repeat(3));}
            var MCtable=MCdoc.createTable(2,2);MCtable.getRow(0).getCell(0).setText("Tabla completa");MCtable.getRow(1).getCell(1).setText("Última celda");MCdoc.createParagraph().createRun().setText("FIN DEL DOCUMENTO");MCdoc.createFooter(org.apache.poi.wp.usermodel.HeaderFooterType.DEFAULT).createParagraph().createRun().setText("PIE COMPLETO");MCbytes=MCDocumentEngine.MCbytes(MCdoc);
        }
        try(XWPFDocument MCcheck=MCDocumentEngine.MCopen(MCbytes)){assertThat(new MCContinuousDocxEditor(MCcheck).MCpreviewHtml()).contains("FIN DEL DOCUMENTO");}
        MCTemplate MCfirst=MCstore.MCsaveTemplate(new MCTemplate(0,"A extenso",MCbytes,MCbytes)),MCsecond=MCtemplate(MCstore,"B breve","Segunda plantilla");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCfirst.MCid(),List.of(MCgroup.MCid()));MCstore.MCsetTemplateGroups(MCsecond.MCid(),List.of(MCgroup.MCid()));MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto","Ana"));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCcreated,"MCgenerateTemplate")).getSelectionModel().selectFirst();return MCcreated;});
        try{MCawaitPreview(MCwindow);MCfx(()->{MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();return null;});Thread.sleep(250);MCfx(()->{
            assertThat(MCpreviewJs(MCwindow,"document.querySelector('#editor').contentEditable")).isEqualTo("true");assertThat(MCpreviewJs(MCwindow,"document.querySelector('#editor p[data-part]').textContent")).isEqualTo("MEMBRETE COMPLETO");assertThat(MCpreviewJs(MCwindow,"document.querySelector('#editor').textContent").toString()).contains("Estimado Ana","FIN DEL DOCUMENTO","Última celda","PIE COMPLETO");
            assertThat(MCpreviewJs(MCwindow,"getComputedStyle(document.querySelector('#ruler-x')).display")).isEqualTo("none");assertThat(MCpreviewJs(MCwindow,"getComputedStyle(document.querySelector('#editor p:not([data-part])')).textAlign")).isEqualTo("center");assertThat(MCpreviewJs(MCwindow,"getComputedStyle(document.querySelector('#editor p:not([data-part]) span')).fontStyle")).isEqualTo("italic");assertThat(MCpreviewJs(MCwindow,"getComputedStyle(document.querySelector('#editor p:not([data-part]) span')).fontWeight")).isEqualTo("700");
            assertThat(((Number)MCpreviewJs(MCwindow,"document.querySelector('#sheet').getBoundingClientRect().width<=document.documentElement.clientWidth?1:0")).intValue()).isEqualTo(1);
            assertThat(MCpreviewJs(MCwindow,"window.scrollY")).isEqualTo(0);MCsnapshotConfigured(MCwindow,"generacion-editable-completa");((TextField)((Map<String,Control>)MCvalue(MCwindow,"MCinputs")).get("nombre")).setText("María");MCinvoke(MCwindow,"MCmakePreview");return null;
        });MCawaitPreview(MCwindow);MCfx(()->{assertThat(MCpreviewJs(MCwindow,"document.querySelector('#editor').textContent").toString()).contains("Estimado María");try(XWPFDocument MCresult=MCDocumentEngine.MCopen(MCvalue(MCwindow,"MCgeneratedBytes"))){assertThat(MCresult.getParagraphs().get(0).getText()).isEqualTo("Estimado María");}((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().select(MCsecond);return null;});MCawaitPreview(MCwindow);MCfx(()->{assertThat(MCpreviewJs(MCwindow,"window.scrollY")).isEqualTo(0);assertThat(MCpreviewJs(MCwindow,"document.querySelector('#editor').textContent")).isEqualTo("Segunda plantilla");return null;});}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCeditorHasNoPageHeaderAndApiFullNameIsNormalizedInFormAndResults()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCDefinition MCfull=MCstore.MCsaveDefinition(new MCDefinition(0,"nombre_completo","Nombre completo","Texto corto",""));MCTemplate MCtemplate=MCtemplate(MCstore,"Nombre","{{nombre_completo}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));MCdata.MCsaveApiBinding(new MCApiBinding(MCfull.MCid(),"DNI","field:nombre_completo"));
        MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));MCstage.show();try{
            MCinvoke(MCwindow,"MCshowEditor");MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();assertThat(MCwindow.MCroot().lookupAll(".pagina-cabecera")).isEmpty();VBox MCpage=(VBox)((StackPane)MCvalue(MCwindow,"MCworkspace")).getChildren().get(0);assertThat(MCpage.getChildren()).containsExactly((Node)MCvalue(MCwindow,"MCeditorPage"));
            MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().selectFirst();assertThat(MCwindow.MCroot().lookupAll(".pagina-cabecera")).hasSize(1);
            Map<String,String> MCvalues=Map.of("nombre_completo","QUISPE MAMANI, JUAN CARLOS");MCLookupRouter.MCResult MCresult=new MCLookupRouter.MCResult("DNI","12345678","Factiliza",MCvalues,MCvalues.keySet(),Set.of(),MCLookupRouter.MCStatus.SUCCESS,"",MCvalues);MCinvoke(MCwindow,"MCapplyApiBindings",new Class<?>[]{long.class,String.class,MCLookupRouter.MCResult.class},MCtemplate.MCid(),"nombre_completo",MCresult);assertThat(((TextField)((Map<String,Control>)MCvalue(MCwindow,"MCinputs")).get("nombre_completo")).getText()).isEqualTo("JUAN CARLOS QUISPE MAMANI");MCinvoke(MCwindow,"MCshowApi");MCinvoke(MCwindow,"MCshowApiResult",new Class<?>[]{MCLookupRouter.MCResult.class},MCresult);assertThat(((VBox)MCvalue(MCwindow,"MCapiResultBox")).lookupAll(".label").stream().map(MCn->((Label)MCn).getText()).toList()).contains("JUAN CARLOS QUISPE MAMANI").doesNotContain("QUISPE MAMANI, JUAN CARLOS");
        }finally{MCstage.close();}return null;});
    }
    @Test void MCclientDocumentsAreDefaultAndGenerationReplacesAnUnmarkedWordWithManualEdits()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);MCContact MCclient=MCdata.MCsaveContact(new MCContact(0,"Persona","Luisito","","","","","","{}"));
        byte[] MCbytes;try(XWPFDocument MCdoc=new XWPFDocument()){MCdoc.createParagraph().createRun().setText("Texto original");MCbytes=MCDocumentEngine.MCbytes(MCdoc);}
        MCClientDocument MCoriginal=MCdata.MCaddClientDocument(MCclient.MCid(),"Solicitud","solicitud.docx","docx",MCbytes);
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowContacts");return MCcreated;});
        try{
            MCfx(()->{assertThat((boolean)MCvalue(MCwindow,"MCshowingClientDetails")).isFalse();assertThat(((ListView<MCClientDocument>)MCvalue(MCwindow,"MCclientDocumentList")).getItems()).hasSize(1);Button MCtoggle=MCvalue(MCwindow,"MCclientDetailsToggle");assertThat(MCtoggle.getText()).isEqualTo("Ver detalles del cliente");MCtoggle.fire();assertThat(MCtoggle.getText()).isEqualTo("Volver a documentos");MCtoggle.fire();MCinvoke(MCwindow,"MCopenClientDocumentForUpdate",new Class<?>[]{MCContact.class,MCClientDocument.class},MCclient,MCoriginal);return null;});
            MCawaitPreview(MCwindow);
            MCfx(()->{
                assertThat(((Map<?,?>)MCvalue(MCwindow,"MCinputs"))).isEmpty();assertThat(((Label)MCvalue(MCwindow,"MCupdateDocumentBanner")).getText()).contains("Luisito","Solicitud");
                VBox MCform=MCvalue(MCwindow,"MCgeneratedForm");assertThat(MCform.getChildren().stream().filter(MCn->MCn instanceof Label).map(MCn->((Label)MCn).getText()).toList()).contains("Este documento no contiene variables. Puedes editar su contenido directamente en el panel del documento.");
                MCpreviewJs(MCwindow,"var p=document.querySelector('#editor p'),r=document.createRange();r.selectNodeContents(p);var sel=window.getSelection();sel.removeAllRanges();sel.addRange(r);document.querySelector('#editor').focus();window.MCstudio.MCcommand('bold');document.execCommand('insertText',false,'Texto corregido');document.execCommand('insertParagraph');document.execCommand('insertText',false,'Segunda línea');document.querySelector('#editor').dispatchEvent(new Event('input',{bubbles:true}));");
                MCinvoke(MCwindow,"MCmakePreview");assertThat(MCdata.MCclientDocuments(MCclient.MCid()).get(0).MCcontentBytes()).isEqualTo(MCbytes);
                MCinvoke(MCwindow,"MCupdateClientDocumentFromGenerator");List<MCClientDocument> MCfound=MCdata.MCclientDocuments(MCclient.MCid());assertThat(MCfound).hasSize(1);assertThat(MCfound.get(0).MCid()).isEqualTo(MCoriginal.MCid());assertThat(MCfound.get(0).MCcontentBytes()).isNotEqualTo(MCbytes);
                try(XWPFDocument MCgenerated=MCDocumentEngine.MCopen(MCfound.get(0).MCcontentBytes())){assertThat(MCgenerated.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly("Texto corregido","Segunda línea");assertThat(MCgenerated.getParagraphs().get(0).getRuns().get(0).isBold()).isTrue();}
                Button MCcollapse=MCvalue(MCwindow,"MCgeneratorVariablesToggle");MCcollapse.fire();assertThat((boolean)MCvalue(MCwindow,"MCgeneratorVariablesCollapsed")).isTrue();assertThat(MCcollapse.getTooltip().getText()).isEqualTo("Mostrar panel de variables");assertThat(((ColumnConstraints)MCvalue(MCwindow,"MCgeneratorFormColumn")).getPrefWidth()).isEqualTo(48);MCcollapse.fire();assertThat((boolean)MCvalue(MCwindow,"MCgeneratorVariablesCollapsed")).isFalse();
                return null;
            });
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCgenerationKeepsManualChangesWhileFormValuesContinueToReplaceMarkers()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCtemplate=MCtemplate(MCstore,"Carta editable","Para {{nombre}}.");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto","Ana"));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCcreated,"MCgenerateTemplate")).getSelectionModel().selectFirst();return MCcreated;});
        try{MCawaitPreview(MCwindow);MCfx(()->{
            MCpreviewJs(MCwindow,"var p=document.querySelector('#editor p'),s=document.createElement('span');s.textContent=' Ajuste manual.';s.style.fontStyle='italic';p.appendChild(s);document.querySelector('#editor').dispatchEvent(new Event('input',{bubbles:true}));");
            ((TextField)((Map<String,Control>)MCvalue(MCwindow,"MCinputs")).get("nombre")).setText("María");MCinvoke(MCwindow,"MCmakePreview");
            try(XWPFDocument MCgenerated=MCDocumentEngine.MCopen(MCvalue(MCwindow,"MCgeneratedBytes"))){assertThat(MCgenerated.getParagraphs().get(0).getText()).isEqualTo("Para María. Ajuste manual.");assertThat(MCgenerated.getParagraphs().get(0).getRuns().stream().filter(MCr->MCr.text().contains("Ajuste manual")).findFirst().orElseThrow().isItalic()).isTrue();}
            ((TextField)((Map<String,Control>)MCvalue(MCwindow,"MCinputs")).get("nombre")).setText("Luis");MCinvoke(MCwindow,"MCmakePreview");
            try(XWPFDocument MCgenerated=MCDocumentEngine.MCopen(MCvalue(MCwindow,"MCgeneratedBytes"))){assertThat(MCgenerated.getParagraphs().get(0).getText()).isEqualTo("Para Luis. Ajuste manual.");}
            return null;
        });}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    private static Object MCpreviewJs(MCStudioWindow MCwindow,String MCscript)throws Exception{return ((javafx.scene.web.WebView)MCvalue(MCwindow,"MCpreview")).getEngine().executeScript(MCscript);}
    private static void MCawaitPreview(MCStudioWindow MCwindow)throws Exception{long MCdeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<MCdeadline){if(MCfx(()->((javafx.scene.web.WebView)MCvalue(MCwindow,"MCpreview")).getEngine().getLoadWorker().getState()==javafx.concurrent.Worker.State.SUCCEEDED&&Boolean.TRUE.equals(MCpreviewJs(MCwindow,"window.previewReady===true"))))return;Thread.sleep(25);}throw new AssertionError("No se cargó la vista previa");}
    @Test void MConeEnterAndRepeatedSynchronizationDoNotAddBlankParagraphsOrSpaces()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCtemplate=MCtemplate(MCstore,"Un Enter","Antes  {{nombre}} después ");MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{MCawaitEditor(MCwindow);MCfx(()->{MCjs(MCwindow,"var editor=document.getElementById('editor'),p=editor.querySelector('p'),r=document.createRange();editor.focus();r.selectNodeContents(p);r.collapse(false);var selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);editor.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));document.execCommand('insertParagraph')");MCinvoke(MCwindow,"MCsyncEditor");MCinvoke(MCwindow,"MCsyncEditor");XWPFDocument MCdoc=MCvalue(MCwindow,"MCdocument");assertThat(MCdoc.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly("Antes  {{nombre}} después ","");MCinvoke(MCwindow,"MCsaveTemplate");return null;});MCawaitEditor(MCwindow);MCfx(()->{MCinvoke(MCwindow,"MCsaveTemplate");try(XWPFDocument MCsaved=MCDocumentEngine.MCopen(MCstore.MCtemplates().get(0).MCedited())){assertThat(MCsaved.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly("Antes  {{nombre}} después ","");}return null;});}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }
    @Test void MCindependentScopeControlsInsertionDragGeneralDefaultsAndExcludesClientReuse()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCStudioData MCdata=new MCStudioData(MCtemp);String MCannual="Año de la Esperanza y el Fortalecimiento de la Democracia";MCDefinition MCoriginal=MCstore.MCsaveDefinition(new MCDefinition(0,"Nombre_del_Anio","Nombre del Año","Texto corto",MCannual));MCDefinition MCdni=MCstore.MCsaveDefinition(new MCDefinition(0,"DNI","DNI","DNI","")),MCname=MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto",""));
        MCTemplate MCtemplate=MCtemplate(MCstore,"Global","{{Persona_1.Nombre_del_Anio}} {{DNI}} {{nombre}} {{Persona_1.DNI}} {{Persona_1.nombre}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));MCstore.MCaddPersona(MCtemplate.MCid(),"Dirigido");MCstore.MCbindDefinition(MCtemplate.MCid(),MCoriginal.MCid(),"Persona_1.Nombre_del_Anio",false,1);MCdata.MCsaveApiBinding(new MCApiBinding(MCoriginal.MCid(),"DNI","field:nombre_completo"));MCstore.MCsaveComplement(MCname.MCid(),MCoriginal.MCid(),true);MCdata.MCsaveContactBinding(new MCContactBinding(0,MCtemplate.MCid(),"viejo","Persona","extra:Nombre_del_Anio","Persona_1.Nombre_del_Anio"));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();return MCcreated;});
        try{MCfx(()->{
            MCinvoke(MCwindow,"MCshowDefinitions");((ListView<MCDefinition>)MCvalue(MCwindow,"MCdefinitionList")).getSelectionModel().select(MCoriginal);RadioButton MCclient=MCvalue(MCwindow,"MCclientScope"),MCglobal=MCvalue(MCwindow,"MCglobalScope");assertThat(((RadioButton)MCvalue(MCwindow,"MCapiScope")).isSelected()).isTrue();MCglobal.fire();assertThat(MCclient.isSelected()).isFalse();MCinvoke(MCwindow,"MCsaveDefinition");MCDefinition MCsaved=MCstore.MCdefinitions().stream().filter(MCd->MCd.MCid()==MCoriginal.MCid()).findFirst().orElseThrow();assertThat(MCsaved.MCbindToClient()).isFalse();MCinvoke(MCwindow,"MCloadDefinition",new Class<?>[]{MCDefinition.class},MCsaved);assertThat(((RadioButton)MCvalue(MCwindow,"MCcomplementScope")).isSelected()).isTrue();MCglobal.fire();MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();((ScrollPane)((BorderPane)MCvalue(MCwindow,"MCdefinitionsPage")).getCenter()).setVvalue(1);MCsnapshotConfigured(MCwindow,"alcance-global");
            MCinvoke(MCwindow,"MCshowEditor");MCinvoke(MCwindow,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCstore.MCtemplates().stream().filter(MCt->MCt.MCid()==MCtemplate.MCid()).findFirst().orElseThrow());return null;
        });MCawaitEditor(MCwindow);MCfx(()->{
            ((ComboBox<MCDocumentStore.MCPersona>)MCvalue(MCwindow,"MCeditorPersona")).getSelectionModel().select(1);MCDefinition MCsaved=MCstore.MCdefinitions().stream().filter(MCd->MCd.MCid()==MCoriginal.MCid()).findFirst().orElseThrow();((ListView<MCDefinition>)MCvalue(MCwindow,"MCvariableList")).getSelectionModel().select(MCsaved);assertThat(MCinvoke(MCwindow,"MCeditorTokenKey",new Class<?>[]{MCDefinition.class},MCsaved)).isEqualTo("Nombre_del_Anio");
            MCjs(MCwindow,"var p=document.querySelector('#editor p'),r=document.createRange();r.selectNodeContents(p);r.collapse(false);var selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);document.dispatchEvent(new Event('selectionchange'))");MCinvoke(MCwindow,"MCinsertSelected");assertThat(((Number)MCjs(MCwindow,"document.querySelectorAll('#editor .variable[data-key=Nombre_del_Anio]').length")).intValue()).isEqualTo(1);
            assertThat(((MCStudioWindow.MCEditorBridge)MCvalue(MCwindow,"MCeditorBridge")).MCbindDroppedDefinition(Long.toString(MCsaved.MCid()),"Nombre_del_Anio")).isTrue();assertThat(((MCStudioWindow.MCEditorBridge)MCvalue(MCwindow,"MCeditorBridge")).MCbindDroppedDefinition(Long.toString(MCsaved.MCid()),"Persona_1.Nombre_del_Anio")).isFalse();MCinvoke(MCwindow,"MCsaveTemplate");return null;
        });MCawaitEditor(MCwindow);MCfx(()->{
            MCinvoke(MCwindow,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().selectFirst();Map<String,Control> MCfields=MCvalue(MCwindow,"MCinputs");assertThat(MCfields).containsKey("Nombre_del_Anio").doesNotContainKey("Persona_1.Nombre_del_Anio");TextField MCglobal=(TextField)MCfields.get("Nombre_del_Anio");assertThat(MCglobal.getText()).isEqualTo(MCannual);VBox MCparent=MCformCard(MCglobal);assertThat(((Label)MCparent.getChildren().get(0)).getText()).isEqualTo("Variables independientes");assertThat(MCparent.getProperties()).doesNotContainKey("persona-key");VBox MCform=MCvalue(MCwindow,"MCgeneratedForm");assertThat(MCform.getChildren().stream().filter(MCn->MCn.getStyleClass().contains("binding-card")).map(MCn->((Label)((VBox)MCn).getChildren().get(0)).getText()).toList()).containsExactly("Cliente / Solicitante","Dirigido","Variables independientes");assertThat(MCformCard(MCfields.get("DNI"))).isNotSameAs(MCparent);assertThat(MCformCard(MCfields.get("nombre"))).isSameAs(MCformCard(MCfields.get("DNI")));
            ((TextField)MCfields.get("DNI")).setText("12345678");((TextField)MCfields.get("nombre")).setText("Ana");((TextField)MCfields.get("Persona_1.DNI")).setText("87654321");((TextField)MCfields.get("Persona_1.nombre")).setText("Luis");Map<String,String> MCvalues=Map.of("nombre_completo","OTRO NOMBRE");MCLookupRouter.MCResult MCresult=new MCLookupRouter.MCResult("DNI","12345678","Factiliza",MCvalues,MCvalues.keySet(),Set.of(),MCLookupRouter.MCStatus.SUCCESS,"",MCvalues);MCinvoke(MCwindow,"MCapplyApiBindings",new Class<?>[]{long.class,String.class,MCLookupRouter.MCResult.class},MCtemplate.MCid(),"DNI",MCresult);assertThat(MCglobal.getText()).isEqualTo(MCannual);assertThat(((Map<String,Set<String>>)MCvalue(MCwindow,"MCcomplementTargets"))).doesNotContainKey("Nombre_del_Anio");MCinvoke(MCwindow,"MCmakePreview");
            try(XWPFDocument MCgenerated=MCDocumentEngine.MCopen(MCvalue(MCwindow,"MCgeneratedBytes"))){assertThat(MCDocumentEngine.MCmarkers(MCgenerated)).isEmpty();assertThat(MCgenerated.getParagraphs().get(0).getText()).contains(MCannual+" 12345678 Ana 87654321 Luis"+MCannual);}
            assertThat(MCdata.MCcontacts()).hasSize(2);for(MCContact MCcontact:MCdata.MCcontacts())assertThat(MCcontact.MCextrasJson()).doesNotContain("Nombre_del_Anio",MCannual);MCinvoke(MCwindow,"MCshowContacts");assertThat(((ComboBox<MCDefinition>)MCvalue(MCwindow,"MCcontactExtraChoice")).getItems()).extracting(MCDefinition::MCid).doesNotContain(MCoriginal.MCid());return null;
        });}finally{MCfx(()->{((Map<String,javafx.animation.PauseTransition>)MCvalue(MCwindow,"MClookupDelays")).values().forEach(javafx.animation.PauseTransition::stop);((Map<String,javafx.animation.PauseTransition>)MCvalue(MCwindow,"MCcomplementDelays")).values().forEach(javafx.animation.PauseTransition::stop);((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }
    @Test void MCtabAndShiftTabStayInDocumentNavigateCellsAndPersistRealTabs()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCtemplate;
        try(XWPFDocument MCdoc=new XWPFDocument()){
            MCdoc.createParagraph().createRun().setText("Antes  después ");var MCtable=MCdoc.createTable(1,2);MCtable.getRow(0).getCell(0).setText("Primera");MCtable.getRow(0).getCell(1).setText("Segunda");byte[] MCbytes=MCDocumentEngine.MCbytes(MCdoc);MCtemplate=MCstore.MCsaveTemplate(new MCTemplate(0,"Tabulaciones",MCbytes,MCbytes));
        }
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{MCawaitEditor(MCwindow);MCfx(()->{
            MCjs(MCwindow,"window.editor=document.getElementById('editor');window.key=function(key,shift,ctrl,meta){return editor.dispatchEvent(new KeyboardEvent('keydown',{key:key,shiftKey:!!shift,ctrlKey:!!ctrl,metaKey:!!meta,bubbles:true,cancelable:true}))};window.choose=function(node,offset){editor.focus();var r=document.createRange();r.setStart(node,offset);r.collapse(true);var s=window.getSelection();s.removeAllRanges();s.addRange(r);document.dispatchEvent(new Event('selectionchange'))};choose(editor.querySelector('p span').firstChild,6)");
            assertThat(MCjs(MCwindow,"key('Tab')")).isEqualTo(false);assertThat(MCjs(MCwindow,"editor.querySelector('p').textContent")).isEqualTo("Antes \t después ");assertThat(MCjs(MCwindow,"editor.querySelector('p').dataset.changed")).isEqualTo("true");
            assertThat(MCjs(MCwindow,"key('Tab',true)")).isEqualTo(false);assertThat(MCjs(MCwindow,"editor.querySelector('p').textContent")).isEqualTo("Antes  después ");
            MCjs(MCwindow,"key('Tab');window.first=editor.querySelector('td');choose(first.querySelector('p span').firstChild,0)");
            assertThat(MCjs(MCwindow,"key('Tab')")).isEqualTo(false);assertThat(MCjs(MCwindow,"window.getSelection().anchorNode.parentElement.closest('td')===editor.querySelectorAll('td')[1]")).isEqualTo(true);
            MCjs(MCwindow,"key('Tab',true)");assertThat(MCjs(MCwindow,"window.getSelection().anchorNode.parentElement.closest('td')===first")).isEqualTo(true);
            MCjs(MCwindow,"key('Tab',true)");assertThat(MCjs(MCwindow,"document.activeElement===editor")).isEqualTo(true);
            MCjs(MCwindow,"choose(editor.querySelectorAll('td')[1].querySelector('p span').firstChild,0);key('Tab')");assertThat(MCjs(MCwindow,"document.activeElement===editor")).isEqualTo(true);
            MCinvoke(MCwindow,"MCsaveTemplate");try(XWPFDocument MCsaved=MCDocumentEngine.MCopen(MCstore.MCtemplates().get(0).MCedited())){assertThat(MCsaved.getParagraphs().get(0).getText()).isEqualTo("Antes \t después ");assertThat(MCsaved.getParagraphs().get(0).getRuns().stream().mapToInt(MCr->MCr.getCTR().sizeOfTabArray()).sum()).isEqualTo(1);}return null;
        });}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCvariableFormattingKeyboardUndoAndSelectionSynchronizeHomeWithoutEditingLoops()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp, false);MCTemplate MCtemplate=MCtemplate(MCstore,"Formato","Antes {{nombre}} después");
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();MCinvoke(MCcreated,"MCshowEditor");MCinvoke(MCcreated,"MCopenTemplate",new Class<?>[]{MCTemplate.class},MCtemplate);return MCcreated;});
        try{MCawaitEditor(MCwindow);MCfx(()->{
            MCjs(MCwindow,"window.editor=document.getElementById('editor');window.key=function(key,shift,ctrl,meta){return editor.dispatchEvent(new KeyboardEvent('keydown',{key:key,shiftKey:!!shift,ctrlKey:ctrl!==false,metaKey:!!meta,bubbles:true,cancelable:true}))};editor.querySelector('.variable').click()");
            assertThat(MCjs(MCwindow,"key('b')")).isEqualTo(false);assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().bold")).isEqualTo(true);
            MCjs(MCwindow,"key('z')");assertThat(MCjs(MCwindow,"getComputedStyle(editor.querySelector('.variable')).fontWeight").toString()).isIn("400","normal");
            MCjs(MCwindow,"key('z',true)");assertThat(MCjs(MCwindow,"getComputedStyle(editor.querySelector('.variable')).fontWeight").toString()).isIn("700","bold");
            MCjs(MCwindow,"editor.querySelector('.variable').click();key('i',false,false,true);key('u');window.MCstudio.MCfontSize(18);window.MCstudio.MCcommand('fontName','Times New Roman');window.MCstudio.MCcommand('foreColor','#123456');window.MCstudio.MCcommand('hiliteColor','#ffee80')");
            assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().italic")).as(MCjs(MCwindow,"editor.innerHTML").toString()).isEqualTo(true);assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().underline")).as(MCjs(MCwindow,"editor.innerHTML").toString()).isEqualTo(true);assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().fontSizePt")).isEqualTo(18);
            MCjs(MCwindow,"key(']')");assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().fontSizePt")).isEqualTo(19);MCjs(MCwindow,"key('[')");
            for(String MCkey:List.of("l","e","r","j")){assertThat(MCjs(MCwindow,"key('"+MCkey+"')")).isEqualTo(false);assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().alignment")).isEqualTo(Map.of("l","left","e","center","r","right","j","justify").get(MCkey));}
            MCjs(MCwindow,"window.MCstudio.MClist('bullet');window.formatNotifications=0;window.reportFormat=MCstudio.MConSelectionFormatChanged;MCstudio.MConSelectionFormatChanged=function(state){formatNotifications++;reportFormat(state)};editor.dispatchEvent(new MouseEvent('mouseup',{bubbles:true}))");return null;
        });
        MCawaitJs(MCwindow,"window.formatNotifications>0");MCfx(()->{
            ComboBox<String> MCfont=MCvalue(MCwindow,"MCfontChoice");ComboBox<Integer> MCsize=MCvalue(MCwindow,"MCfontSizeChoice");assertThat(MCfont.getValue()).isEqualTo("Times New Roman");assertThat(MCsize.getValue()).isEqualTo(18);
            Map<String,Button> MCbuttons=MCvalue(MCwindow,"MCselectionFormatButtons");for(String MCstate:List.of("bold","italic","underline","justify","bulletList"))assertThat(MCbuttons.get(MCstate).getStyleClass()).contains("ribbon-btn-active");for(String MCstate:List.of("left","center","right","numberedList"))assertThat(MCbuttons.get(MCstate).getStyleClass()).doesNotContain("ribbon-btn-active");
            assertThat(((ColorPicker)MCvalue(MCwindow,"MCeditorTextColor")).getValue()).isEqualTo(javafx.scene.paint.Color.web("#123456"));assertThat(((ColorPicker)MCvalue(MCwindow,"MCeditorHighlightColor")).getValue()).isEqualTo(javafx.scene.paint.Color.web("#ffee80"));
            for(boolean MCdark:List.of(false,true)){Application.setUserAgentStylesheet(MCdark?new PrimerDark().getUserAgentStylesheet():new PrimerLight().getUserAgentStylesheet());MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();assertThat(MCbuttons.get("bold").getBackground()).isNotEqualTo(MCbuttons.get("left").getBackground());assertThat(MCbuttons.get("bold").getBorder()).isNotEqualTo(MCbuttons.get("left").getBorder());}
            MCjs(MCwindow,"window.MCstudio.MCnotifySelectionFormat();window.beforeSync=editor.innerHTML");return null;
        });MCfx(()->{
            assertThat((Boolean)MCvalue(MCwindow,"MCupdatingToolbarFromSelection")).isEqualTo(false);assertThat(MCjs(MCwindow,"editor.innerHTML===window.beforeSync")).isEqualTo(true);
            MCjs(MCwindow,"var r=document.createRange();r.setStart(editor.querySelector('p span').firstChild,1);r.collapse(true);var s=window.getSelection();s.removeAllRanges();s.addRange(r);document.dispatchEvent(new Event('selectionchange'));window.MCstudio.MCnotifySelectionFormat()");return null;
        });MCfx(()->{
            assertThat(((ComboBox<Integer>)MCvalue(MCwindow,"MCfontSizeChoice")).getValue()).isEqualTo(12);assertThat(((ComboBox<String>)MCvalue(MCwindow,"MCfontChoice")).getValue()).isEqualTo("Arial");Map<String,Button> MCbuttons=MCvalue(MCwindow,"MCselectionFormatButtons");for(String MCstate:List.of("bold","italic","underline"))assertThat(MCbuttons.get(MCstate).getStyleClass()).doesNotContain("ribbon-btn-active");
            MCjs(MCwindow,"key('b');window.MCstudio.MCfontSize(13)");assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().bold")).isEqualTo(true);assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().fontSizePt")).isEqualTo(13);
            MCjs(MCwindow,"document.execCommand('insertText',false,'X')");assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().fontSizePt")).isEqualTo(13);assertThat(MCjs(MCwindow,"document.getElementById('editor').textContent").toString()).startsWith("AXntes");MCjs(MCwindow,"key('z');key('y');key('z')");assertThat(MCjs(MCwindow,"editor.textContent")).isEqualTo("Antes ⟦nombre⟧ después");
            MCjs(MCwindow,"var r=document.createRange();r.selectNodeContents(editor.querySelector('p'));var s=window.getSelection();s.removeAllRanges();s.addRange(r);document.dispatchEvent(new Event('selectionchange'));window.MCstudio.MCfontSize(22)");assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().fontSizePt")).isEqualTo(22);
            MCjs(MCwindow,"window.beforeSync=editor.innerHTML;window.MCstudio.MCnotifySelectionFormat()");return null;
        });MCfx(()->{
            assertThat(MCjs(MCwindow,"editor.innerHTML===window.beforeSync")).isEqualTo(true);assertThat(MCjs(MCwindow,"key('s',false,false,true)")).isEqualTo(false);return null;
        });MCawaitEditor(MCwindow);MCfx(()->{
            try(XWPFDocument MCsaved=MCDocumentEngine.MCopen(MCstore.MCtemplates().get(0).MCedited())){assertThat(MCsaved.getParagraphs().get(0).getText()).isEqualTo("Antes {{nombre}} después");var MCvariable=MCsaved.getParagraphs().get(0).getRuns().stream().filter(MCr->MCr.text().equals("{{nombre}}")).findFirst().orElseThrow();assertThat(MCvariable.isBold()).isTrue();assertThat(MCvariable.isItalic()).isTrue();assertThat(MCvariable.getUnderline()).isEqualTo(org.apache.poi.xwpf.usermodel.UnderlinePatterns.SINGLE);assertThat(MCvariable.getFontSizeAsDouble()).isEqualTo(22);assertThat(MCvariable.getColor()).isEqualTo("123456");}
            MCjs(MCwindow,"document.querySelector('#editor .variable').click()");assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().highlightColor")).isEqualTo("#ffee80");
            MCjs(MCwindow,"window.MCstudio.MCcommand('underline')");assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().underline")).isEqualTo(false);assertThat(MCjs(MCwindow,"window.MCstudio.MCselectionFormat().bold")).isEqualTo(true);
            MCinvoke(MCwindow,"MCsyncEditor");XWPFDocument MCcleared=MCvalue(MCwindow,"MCdocument");var MCvariable=MCcleared.getParagraphs().get(0).getRuns().stream().filter(MCr->MCr.text().equals("{{nombre}}")).findFirst().orElseThrow();assertThat(MCvariable.getUnderline()).isEqualTo(org.apache.poi.xwpf.usermodel.UnderlinePatterns.NONE);assertThat(MCvariable.getFontSizeAsDouble()).isEqualTo(22);return null;
        });}finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());return null;});}
    }

    @Test void MCvariableScopeHasFiveExclusiveModesAndOnlyTheSelectedExtraCardIsManaged()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);
        MCDefinition MCclient=MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto",""));
        MCDefinition MCglobal=MCstore.MCsaveDefinition(new MCDefinition(0,"global","Global","Texto corto","",false,"dd/MM/yyyy",false));
        MCDefinition MCdate=MCstore.MCsaveDefinition(new MCDefinition(0,"fecha","Fecha","Fecha","",true,"dd/MM/yyyy",true));
        MCDefinition MCapi=MCstore.MCsaveDefinition(new MCDefinition(0,"api","API","Texto corto",""));
        MCDefinition MCcomplement=MCstore.MCsaveDefinition(new MCDefinition(0,"extra","Extra","Texto corto",""));
        MCstore.MCsaveComplement(MCcomplement.MCid(),MCclient.MCid(),false);
        new MCStudioData(MCtemp).MCsaveApiBinding(new MCApiBinding(MCapi.MCid(),"DNI","field:nombres"));
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));
            try{
                ToggleGroup MCscope=MCvalue(MCwindow,"MCvariableScope");assertThat(MCscope.getToggles()).hasSize(5);
                Map<MCDefinition,String> MCmodes=new LinkedHashMap<>();MCmodes.put(MCclient,"MCclientScope");MCmodes.put(MCglobal,"MCglobalScope");MCmodes.put(MCcomplement,"MCcomplementScope");MCmodes.put(MCapi,"MCapiScope");MCmodes.put(MCdate,"MCdateScope");
                for(var MCentry:MCmodes.entrySet()){
                    MCinvoke(MCwindow,"MCloadDefinition",new Class<?>[]{MCDefinition.class},MCentry.getKey());assertThat(MCscope.getSelectedToggle()).isSameAs(MCvalue(MCwindow,MCentry.getValue()));
                    for(var MCcard:Map.of("MCdefinitionApiCard","MCapiScope","MCdefinitionComplementCard","MCcomplementScope","MCdefinitionDateCard","MCdateScope").entrySet()){
                        Node MCnode=MCvalue(MCwindow,MCcard.getKey());boolean MCshown=MCentry.getValue().equals(MCcard.getValue());assertThat(MCnode.isVisible()).isEqualTo(MCshown);assertThat(MCnode.isManaged()).isEqualTo(MCshown);
                    }
                }
                ((RadioButton)MCvalue(MCwindow,"MCapiScope")).fire();MCinvoke(MCwindow,"MCsaveDefinition");
                MCDefinition MCsaved=MCstore.MCdefinitions().stream().filter(MCd->MCd.MCid()==MCdate.MCid()).findFirst().orElseThrow();assertThat(MCsaved.MCbindToClient()).isTrue();assertThat(MCsaved.MCautoCurrentDate()).isFalse();assertThat(new MCStudioData(MCtemp).MCapiBinding(MCsaved.MCid())).isNotNull();
                MCinvoke(MCwindow,"MCnewDefinition");assertThat(((RadioButton)MCvalue(MCwindow,"MCclientScope")).isSelected()).isTrue();
                for(String MCcard:List.of("MCdefinitionApiCard","MCdefinitionComplementCard","MCdefinitionDateCard"))assertThat(((Node)MCvalue(MCwindow,MCcard)).isManaged()).isFalse();
            }finally{MCstage.close();}return null;
        });
    }

    @Test void MCgodModeTogglesImmediatelyAndBatchFormsKeepSeparateEditableValuesAndPreviewMoreThanTenPages()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);byte[] MCbytes;
        try(XWPFDocument MCdoc=new XWPFDocument()){
            for(int MCi=0;MCi<12;MCi++){XWPFParagraph MCp=MCdoc.createParagraph();if(MCi>0)MCp.setPageBreak(true);MCp.createRun().setText("Página "+(MCi+1)+" · {{nombre}} · {{global}}");}MCbytes=MCDocumentEngine.MCbytes(MCdoc);
        }
        MCTemplate MCtemplate=MCstore.MCsaveTemplate(new MCTemplate(0,"Largo",MCbytes,MCbytes));MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Grupo");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        MCstore.MCsaveDefinition(new MCDefinition(0,"nombre","Nombre","Texto corto",""));MCstore.MCsaveDefinition(new MCDefinition(0,"global","Global","Texto corto","",false,"dd/MM/yyyy",false));
        AtomicReference<MCStudioWindow> MCref=new AtomicReference<>();
        MCfx(()->{
            Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCref.set(MCwindow);MCstage.setScene(MCscene(MCwindow));MCstage.show();
            ((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getSelectionModel().selectFirst();
            VBox MCheading=MCvalue(MCwindow,"MCgeneratorHeader");HBox MCmodes=MCvalue(MCwindow,"MCgenerationModes");assertThat(MCheading.getChildren()).doesNotContain(MCmodes);
            CheckBox MCgod=MCvalue(MCwindow,"MCgodMode");MCgod.fire();assertThat(MCstore.MCgodModeEnabled()).isTrue();assertThat(MCheading.getChildren()).contains(MCmodes);
            ((ToggleButton)MCvalue(MCwindow,"MCbatchMode")).fire();BorderPane MCpage=MCvalue(MCwindow,"MCbatchPage");MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();
            assertThat(MCbuttonLabels(MCpage)).contains("Previsualizar","Descargar .ZIP","DOCX","PDF","Subir Excel","+ Agregar otro documento / cliente").doesNotContain("Imprimir","Abrir en Word","Guardar DOCX","Guardar PDF");
            List<?> MCitems=MCvalue(MCwindow,"MCbatchItems");assertThat(MCitems).hasSize(1);MCinvoke(MCwindow,"MCaddBatchItem",new Class<?>[]{Map.class},Map.of("nombre","Luis","global","Común"));assertThat(MCitems).hasSize(2);
            MCStudioWindow MCfirst=MCvalue(MCitems.get(0),"MCform"),MCsecond=MCvalue(MCitems.get(1),"MCform");Map<String,Control> MCfirstInputs=MCvalue(MCfirst,"MCinputs"),MCsecondInputs=MCvalue(MCsecond,"MCinputs");
            ((TextField)MCfirstInputs.get("nombre")).setText("Ana");assertThat(((TextField)MCsecondInputs.get("nombre")).getText()).isEqualTo("Luis");assertThat(((TextField)MCsecondInputs.get("global")).getText()).isEqualTo("Común");
            MCinvoke(MCwindow,"MCpreviewBatch");assertThat(((Label)MCvalue(MCwindow,"MCbatchPosition")).getText()).contains("Documento 1 de 2","Ana");
            ((Button)MCvalue(MCwindow,"MCbatchNext")).fire();assertThat(((Label)MCvalue(MCwindow,"MCbatchPosition")).getText()).contains("Documento 2 de 2","Luis");
            return null;
        });
        MCStudioWindow MCwindow=MCref.get();
        try{
            long MCdeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);boolean MCready=false;
            while(System.nanoTime()<MCdeadline){MCready=MCfx(()->Boolean.TRUE.equals(((javafx.scene.web.WebView)MCvalue(MCwindow,"MCbatchPreview")).getEngine().executeScript("window.previewReady===true")));if(MCready)break;Thread.sleep(25);}assertThat(MCready).isTrue();Thread.sleep(200);
            MCfx(()->{
                javafx.scene.web.WebView MCweb=MCvalue(MCwindow,"MCbatchPreview");assertThat(MCweb.getHeight()).isGreaterThan(100);assertThat(((Number)MCweb.getEngine().executeScript("document.querySelectorAll('.page-slot').length")).intValue()).isGreaterThan(10);
                MCsnapshotConfigured(MCwindow,"generacion-masiva");MCweb.getEngine().executeScript("window.scrollTo(0,9999)");((Button)MCvalue(MCwindow,"MCbatchPrevious")).fire();return null;
            });
            long MCresetDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);boolean MCreset=false;
            while(System.nanoTime()<MCresetDeadline){MCreset=MCfx(()->Boolean.TRUE.equals(((javafx.scene.web.WebView)MCvalue(MCwindow,"MCbatchPreview")).getEngine().executeScript("window.previewReady===true && document.body.textContent.indexOf('Ana')>=0 && document.documentElement.scrollTop===0")));if(MCreset)break;Thread.sleep(25);}assertThat(MCreset).isTrue();
            MCfx(()->{
                MCinvoke(MCwindow,"MCpopulateBatch",new Class<?>[]{List.class},List.of(Map.of("nombre","Excel 1","global","Común"),Map.of("nombre","Excel 2","global","Común"),Map.of("nombre","Excel 3","global","Común")));
                List<?> MCimported=MCvalue(MCwindow,"MCbatchItems");assertThat(MCimported).hasSize(3);MCStudioWindow MCthird=MCvalue(MCimported.get(2),"MCform");assertThat(((Map<String,Control>)MCvalue(MCthird,"MCinputs"))).containsKeys("nombre","global");assertThat(((byte[])MCvalue(MCthird,"MCgeneratedBytes"))).isNotEmpty();
                ((TextField)((Map<String,Control>)MCvalue(MCthird,"MCinputs")).get("nombre")).setText("Editable");assertThat(((TextField)((Map<String,Control>)MCvalue(MCthird,"MCinputs")).get("nombre")).getText()).isEqualTo("Editable");
                CheckBox MCgod=MCvalue(MCwindow,"MCgodMode");MCgod.fire();assertThat(MCstore.MCgodModeEnabled()).isFalse();assertThat(((VBox)MCvalue(MCwindow,"MCgeneratorHeader")).getChildren()).doesNotContain((HBox)MCvalue(MCwindow,"MCgenerationModes"));
                assertThat(((BorderPane)MCvalue(MCwindow,"MCgeneratorPage")).getCenter()).isSameAs(MCvalue(MCwindow,"MCgeneratorColumns"));return null;
            });
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @Test void MCexcelMappingBlocksMissingVariablesHighlightsUsedCellsAndImportsEditableBatchRows()throws Exception{
        MCfx(()->{
            Stage MCowner=new Stage();Scene MCscene=new Scene(new StackPane(),1200,800);MCscene.getStylesheets().add(MCTemplateCatalogUiTest.class.getResource("/css/studio.css").toExternalForm());MCowner.setScene(MCscene);MCowner.show();
            List<MCVariable> MCvariables=List.of(new MCVariable(0,0,"nombre","Nombre","Texto corto","",false,1),new MCVariable(0,0,"global","Global","Texto corto","",false,2));
            var MCsheet=new MCExcelBatch.MCSheet("Datos",List.of(List.of("Nombre","Común"),List.of("Ana",""),List.of("Luis","")),2);
            MCExcelMappingDialog MCmapping=new MCExcelMappingDialog(MCowner,List.of(MCsheet),MCvariables);Dialog<List<Map<String,String>>> MCdialog=MCvalue(MCmapping,"MCdialog");
            try{
                MCdialog.show();ButtonType MCgenerate=MCvalue(MCmapping,"MCgenerate");Button MCbutton=(Button)MCdialog.getDialogPane().lookupButton(MCgenerate);assertThat(MCbutton.isDisabled()).isTrue();
                Map<String,?> MCcontrols=MCvalue(MCmapping,"MCcontrols");MCinvoke(MCcontrols.get("nombre"),"MCplace",new Class<?>[]{String.class},"A2");assertThat(MCbutton.isDisabled()).isTrue();assertThat(((Label)MCvalue(MCmapping,"MCvalidation")).getText()).contains("global");
                MCinvoke(MCcontrols.get("global"),"MCplace",new Class<?>[]{String.class},"B1");assertThat(MCbutton.isDisabled()).isFalse();assertThat(((Label)MCvalue(MCmapping,"MCvalidation")).getText()).contains("100%","2 documentos");
                MCdialog.getDialogPane().applyCss();MCdialog.getDialogPane().layout();TableView<?> MCtable=MCvalue(MCmapping,"MCtable");MCtable.refresh();MCtable.layout();
                assertThat(MCtable.lookupAll(".excel-cell-used")).isNotEmpty();MCsnapshotNode(MCdialog.getDialogPane(),"excel-mapping");assertThat(((TextField)MCvalue(MCcontrols.get("nombre"),"MCto")).getText()).isEqualTo("A3");
                ((TextField)MCvalue(MCcontrols.get("global"),"MCto")).setText("B2");assertThat(MCbutton.isDisabled()).isFalse();
                ((TextField)MCvalue(MCcontrols.get("global"),"MCto")).setText("A9");assertThat(MCbutton.isDisabled()).isTrue();assertThat(((Label)MCvalue(MCmapping,"MCvalidation")).getText()).contains("columna");
                ((TextField)MCvalue(MCcontrols.get("global"),"MCto")).setText("B1");MCbutton.fire();
                assertThat(MCdialog.getResult()).containsExactly(Map.of("nombre","Ana","global","Común"),Map.of("nombre","Luis","global","Común"));
            }finally{MCdialog.close();MCowner.close();}return null;
        });
    }

    @Test void MClibraryKeepsSecondarySortInsideMemberAndNonmemberBlocks()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Grupo");
        MCTemplate MCz=MCtemplate(MCstore,"Zeta",""),MCb=MCtemplate(MCstore,"Beta",""),MCa=MCtemplate(MCstore,"Alfa",""),MCc=MCtemplate(MCstore,"Carta","");
        MCstore.MCsetTemplateGroups(MCz.MCid(),List.of(MCgroup.MCid()));MCstore.MCsetTemplateGroups(MCb.MCid(),List.of(MCgroup.MCid()));
        MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCwindow=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCwindow));try{
            MCinvoke(MCwindow,"MCshowLibrary");ListView<MCTemplate> MCcatalog=MCvalue(MCwindow,"MClibraryList");assertThat(MCcatalog.getItems()).extracting(MCTemplate::MCid).containsExactly(MCb.MCid(),MCz.MCid(),MCa.MCid(),MCc.MCid());
            ((ComboBox<String>)MCvalue(MCwindow,"MClibrarySort")).setValue("Nombre Z-A");assertThat(MCcatalog.getItems()).extracting(MCTemplate::MCid).containsExactly(MCz.MCid(),MCb.MCid(),MCc.MCid(),MCa.MCid());
        }finally{MCstage.close();}return null;});
    }

    @Test void MCvariableChangesRefreshOpenViewsAndKeepGenerationEditsAndSelection()throws Exception{
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);
        MCDefinition MCdefinition=MCstore.MCsaveDefinition(new MCDefinition(0,"dato","Dato anterior","Texto corto","Inicial",false,"dd/MM/yyyy",false));
        MCTemplate MCtemplate=MCtemplate(MCstore,"Carta reactiva","{{dato}}");MCTemplateGroup MCgroup=MCstore.MCsaveGroup(0,"Cartas");MCstore.MCsetTemplateGroups(MCtemplate.MCid(),List.of(MCgroup.MCid()));
        MCStudioWindow MCwindow=MCfx(()->{Stage MCstage=new Stage();MCStudioWindow MCcreated=new MCStudioWindow(MCstage,MCstore);MCstage.setScene(MCscene(MCcreated));MCstage.show();
            MCinvoke(MCcreated,"MCshowGenerator");((ComboBox<MCTemplate>)MCvalue(MCcreated,"MCgenerateTemplate")).getSelectionModel().selectFirst();
            ((TextField)((Map<String,Control>)MCvalue(MCcreated,"MCinputs")).get("dato")).setText("Edición del formulario");
            ((TextField)MCvalue(MCcreated,"MCgenerateSearch")).setText("Carta");
            ((XWPFDocument)MCvalue(MCcreated,"MCgenerationDocument")).getParagraphs().get(0).createRun().setText(" Edición directa");return MCcreated;});
        try{
            Object MCdocument=MCfx(()->MCvalue(MCwindow,"MCgenerationDocument"));
            // A separate store instance must invalidate the same database's views.
            MCDocumentStore MCother=new MCDocumentStore(MCtemp,false);
            MCother.MCsaveDefinition(new MCDefinition(MCdefinition.MCid(),"dato","Dato actualizado","Texto largo","Nuevo",false,"dd/MM/yyyy",false));
            MCfx(()->{
                assertThat(((ComboBox<MCTemplate>)MCvalue(MCwindow,"MCgenerateTemplate")).getValue().MCid()).isEqualTo(MCtemplate.MCid());
                assertThat(((ComboBox<MCTemplateGroup>)MCvalue(MCwindow,"MCgenerateGroup")).getValue().MCid()).isEqualTo(MCgroup.MCid());
                assertThat(((TextField)MCvalue(MCwindow,"MCgenerateSearch")).getText()).isEqualTo("Carta");
                Map<String,MCDefinition> MCdefinitions=MCvalue(MCwindow,"MCformDefinitions");assertThat(MCdefinitions.get("dato").MClabel()).isEqualTo("Dato actualizado");
                assertThat(((TextField)((Map<String,Control>)MCvalue(MCwindow,"MCinputs")).get("dato")).getText()).isEqualTo("Edición del formulario");
                assertThat((Object)MCvalue(MCwindow,"MCgenerationDocument")).isSameAs(MCdocument);assertThat(((XWPFDocument)MCdocument).getParagraphs().get(0).getText()).contains("Edición directa");
                // Navigate in the very same FX turn as the write: no event-loop delay is allowed.
                MCstore.MCsaveDefinition(new MCDefinition(0,"nuevo","Nueva variable","Texto corto",""));
                MCinvoke(MCwindow,"MCshowLibrary");assertThat(((ListView<MCDefinition>)MCvalue(MCwindow,"MCvariableList")).getItems()).extracting(MCDefinition::MCkey).contains("nuevo");
                MCinvoke(MCwindow,"MCshowEditor");assertThat(((ListView<MCDefinition>)MCvalue(MCwindow,"MCvariableList")).getItems()).extracting(MCDefinition::MClabel).contains("Dato actualizado","Nueva variable");
                MCinvoke(MCwindow,"MCshowGenerator");assertThat(((Map<String,MCDefinition>)MCvalue(MCwindow,"MCformDefinitions")).get("dato").MClabel()).isEqualTo("Dato actualizado");return null;
            });
            MCother.MCdeleteDefinition(MCother.MCdefinitions().stream().filter(MCd->MCd.MCkey().equals("nuevo")).findFirst().orElseThrow().MCid());
            MCfx(()->{assertThat(((ListView<MCDefinition>)MCvalue(MCwindow,"MCvariableList")).getItems()).extracting(MCDefinition::MCkey).doesNotContain("nuevo").contains("dato");assertThat(((Map<String,MCDefinition>)MCvalue(MCwindow,"MCformDefinitions"))).containsKey("dato");return null;});
        }finally{MCfx(()->{((Stage)MCvalue(MCwindow,"MCstage")).close();return null;});}
    }

    @FunctionalInterface private interface MCDialogCheck {void MCcheck(DialogPane MCpane)throws Exception;}
    private static AtomicReference<Throwable> MCanswerDialog(ButtonType MCanswer,MCDialogCheck MCcheck){AtomicReference<Throwable> MCproblem=new AtomicReference<>();Platform.runLater(()->{DialogPane MCpane=MCdialogPane();try{MCcheck.MCcheck(MCpane);}catch(Throwable MCe){MCproblem.set(MCe);}finally{((Button)MCpane.lookupButton(MCanswer)).fire();}});return MCproblem;}
    private static DialogPane MCdialogPane(){return javafx.stage.Window.getWindows().stream().filter(javafx.stage.Window::isShowing).map(MCw->MCw.getScene().getRoot()).filter(MCp->MCp instanceof DialogPane).map(MCp->(DialogPane)MCp).findFirst().orElseThrow();}
    private static Object MCjs(MCStudioWindow MCwindow,String MCscript)throws Exception{return ((javafx.scene.web.WebView)MCvalue(MCwindow,"MCrichEditor")).getEngine().executeScript(MCscript);}
    private static void MCawaitEditor(MCStudioWindow MCwindow)throws Exception{MCawaitJs(MCwindow,"typeof window.MCstudio!=='undefined'",true);}
    private static void MCawaitJs(MCStudioWindow MCwindow,String MCcondition)throws Exception{MCawaitJs(MCwindow,MCcondition,false);}
    private static void MCawaitJs(MCStudioWindow MCwindow,String MCcondition,boolean MCrequireReady)throws Exception{
        long MCdeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<MCdeadline){if(MCfx(()->(!MCrequireReady||Boolean.TRUE.equals(MCvalue(MCwindow,"MCeditorReady")))&&Boolean.TRUE.equals(MCjs(MCwindow,MCcondition))))return;Thread.sleep(25);}throw new AssertionError("El editor no alcanzó el estado esperado: "+MCcondition);
    }

    private static VBox MCformCard(Node MCinput){Node MCnode=MCinput;while(MCnode!=null&&!MCnode.getStyleClass().contains("binding-card"))MCnode=MCnode.getParent();assertThat(MCnode).isInstanceOf(VBox.class);return (VBox)MCnode;}
    private static List<String> MCbuttonLabels(javafx.scene.Parent MCpage){return MCpage.lookupAll(".button").stream().filter(MCn->MCn instanceof Button).map(MCn->((Button)MCn).getText()).toList();}
    private static void MCupdateCell(ListCell<MCTemplate> MCcell,MCTemplate MCvalue)throws Exception{Method MCmethod=MCcell.getClass().getDeclaredMethod("updateItem",MCTemplate.class,boolean.class);MCmethod.setAccessible(true);MCmethod.invoke(MCcell,MCvalue,false);}

    private static Scene MCscene(MCStudioWindow MCwindow){Scene MCscene=new Scene(MCwindow.MCroot(),1280,800);for(String MCfile:List.of("/css/app.css","/css/studio.css"))MCscene.getStylesheets().add(MCTemplateCatalogUiTest.class.getResource(MCfile).toExternalForm());return MCscene;}
    private static MCTemplate MCtemplate(MCDocumentStore MCstore,String MCname,String MCtext)throws Exception{try(XWPFDocument MCdocument=new XWPFDocument()){MCdocument.createParagraph().createRun().setText(MCtext);byte[] MCbytes=MCDocumentEngine.MCbytes(MCdocument);return MCstore.MCsaveTemplate(new MCTemplate(0,MCname,MCbytes,MCbytes));}}
    private static void MCsnapshotConfigured(MCStudioWindow MCwindow,String MCname)throws Exception{
        if(System.getProperty("studio.ui.snapshots")==null)return;
        Node MCpage=((StackPane)MCvalue(MCwindow,"MCworkspace")).getChildren().get(0);MCpage.setOpacity(1);MCpage.setTranslateY(0);
        for(boolean MCdark:List.of(false,true)){Application.setUserAgentStylesheet(MCdark?new PrimerDark().getUserAgentStylesheet():new PrimerLight().getUserAgentStylesheet());MCwindow.MCroot().applyCss();MCwindow.MCroot().layout();MCsnapshot(MCwindow,MCname+(MCdark?"-dark":"-light"));}Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());
    }
    private static void MCsnapshot(MCStudioWindow MCwindow,String MCname)throws Exception{MCsnapshotNode(MCwindow.MCroot(),MCname);}
    private static void MCsnapshotNode(Node MCnode,String MCname)throws Exception{
        String MCdirectory=System.getProperty("studio.ui.snapshots");if(MCdirectory==null)return;
        javafx.scene.image.WritableImage MCpixels=MCnode.snapshot(null,null);java.awt.image.BufferedImage MCimage=new java.awt.image.BufferedImage((int)MCpixels.getWidth(),(int)MCpixels.getHeight(),java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for(int MCy=0;MCy<MCimage.getHeight();MCy++)for(int MCx=0;MCx<MCimage.getWidth();MCx++)MCimage.setRGB(MCx,MCy,MCpixels.getPixelReader().getArgb(MCx,MCy));Path MCpath=Path.of(MCdirectory);Files.createDirectories(MCpath);javax.imageio.ImageIO.write(MCimage,"png",MCpath.resolve(MCname+".png").toFile());
    }
    private static <T> T MCfx(Callable<T> MCaction)throws Exception{CompletableFuture<T> MCresult=new CompletableFuture<>();Platform.runLater(()->{try{MCresult.complete(MCaction.call());}catch(Throwable MCe){MCresult.completeExceptionally(MCe);}});return MCresult.get(30,TimeUnit.SECONDS);}
    private static Object MCinvoke(Object MCtarget,String MCname)throws Exception{return MCinvoke(MCtarget,MCname,new Class<?>[0]);}
    private static Object MCinvoke(Object MCtarget,String MCname,Class<?>[] MCtypes,Object...MCargs)throws Exception{Method MCmethod=MCtarget.getClass().getDeclaredMethod(MCname,MCtypes);MCmethod.setAccessible(true);return MCmethod.invoke(MCtarget,MCargs);}
    @SuppressWarnings("unchecked") private static <T> T MCvalue(Object MCtarget,String MCname)throws Exception{Field MCfield=MCtarget.getClass().getDeclaredField(MCname);MCfield.setAccessible(true);return (T)MCfield.get(MCtarget);}
}
