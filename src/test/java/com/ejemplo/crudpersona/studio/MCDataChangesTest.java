package com.ejemplo.crudpersona.studio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import static org.assertj.core.api.Assertions.*;

class MCDataChangesTest {
    @TempDir Path MCtemp;

    @Test void MCstoresShareCommittedChangesAndCanUnsubscribe()throws Exception {
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);
        MCStudioData MCdata=new MCStudioData(MCtemp);
        MCApiCredentialStore MCcredentials=new MCApiCredentialStore(MCtemp);
        List<String> MCtopics=new ArrayList<>();
        Consumer<String> MClistener=MCtopics::add;
        MCstore.addChangeListener(MClistener);
        MCstore.addChangeListener(MClistener);
        MCDocumentStore MCother=new MCDocumentStore(MCtemp.resolve("."),false);
        MCother.MCsaveDefinition(new MCDocumentStore.MCDefinition(0,"dato","Dato","Texto corto",""));
        assertThat(MCtopics).containsExactly("variables");
        assertThat(MCstore.MCdefinitions()).hasSize(1);
        MCtopics.clear();
        MCdata.MCsaveContact(new MCStudioData.MCContact(0,"Persona","Ana","","DNI","12345678","","","{}"));
        MCcredentials.MCadd("Prueba","Factiliza","fixture-token");
        assertThat(MCtopics).contains("clients","credentials");
        MCstore.removeChangeListener(MClistener);MCtopics.clear();
        MCother.MCsaveGroup(0,"Grupo");assertThat(MCtopics).isEmpty();
    }

    @Test void MCcallbacksSeeCommittedDataAndFailedWritesDoNotAnnounceChanges()throws Exception {
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);
        List<String> MCseen=new ArrayList<>();
        MCstore.addChangeListener(MCtopic->{
            try{MCseen.add(MCstore.MCgroups().get(0).MCname());}
            catch(Exception MCe){throw new AssertionError(MCe);}
        });
        MCstore.MCsaveGroup(0,"Grupo");assertThat(MCseen).containsExactly("Grupo");
        MCseen.clear();
        assertThatThrownBy(()->MCstore.MCsaveGroup(0,"Grupo")).isInstanceOf(java.sql.SQLException.class);
        assertThat(MCseen).isEmpty();
        MCDocumentStore MCisolated=new MCDocumentStore(MCtemp.resolve("other"),false);
        MCisolated.MCsaveGroup(0,"Otro");assertThat(MCseen).isEmpty();
    }

    @Test void MCzipImportsAndRestoreNotifyAfterCompleting()throws Exception {
        MCDocumentStore MCstore=new MCDocumentStore(MCtemp,false);
        MCStudioData MCdata=new MCStudioData(MCtemp);new MCApiCredentialStore(MCtemp);
        MCStudioTransfer MCtransfer=new MCStudioTransfer(MCstore,MCdata);
        List<String> MCtopics=new ArrayList<>();MCdata.addChangeListener(MCtopics::add);
        MCstore.MCsaveDefinition(new MCDocumentStore.MCDefinition(0,"dato","Dato","Texto corto",""));
        Path MCzip=MCtemp.resolve("templates.zip"),MCbackup=MCtemp.resolve("backup.dsbk");
        MCtopics.clear();MCtransfer.MCexportConfiguration(MCzip);
        assertThat(MCtopics).containsExactly("backups");
        MCtopics.clear();MCtransfer.MCimportConfiguration(MCzip,MCStudioTransfer.MCConflict.KEEP);
        assertThat(MCtopics).contains("backups");
        MCtransfer.MCbackup(MCbackup,"test-password".toCharArray());
        MCtopics.clear();MCtransfer.MCrestore(MCbackup,"test-password".toCharArray());
        assertThat(MCtopics).containsExactly("backups");
    }
}
