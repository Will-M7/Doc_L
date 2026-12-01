package com.ejemplo.crudpersona.studio;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class MCInstallerAssetsTest {
    @Test void MCtermsAreNonemptyUtf8WithBomAndOnlyCrLfLineEndings()throws Exception {
        byte[] MCbytes=Files.readAllBytes(Path.of("installer","TERMINOS_Y_CONDICIONES.txt"));
        assertThat(MCbytes).startsWith((byte)0xef,(byte)0xbb,(byte)0xbf);
        String MCterms=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(MCbytes,3,MCbytes.length-3)).toString();
        assertThat(MCterms).isNotBlank().contains("Estudio Documental","ACEPTACIÓN","LICENCIA","RESPALDOS","APIs","CLAVES API","LIMITACIÓN DE RESPONSABILIDAD","PROPIEDAD INTELECTUAL","© 2026");
        assertThat(MCterms).contains("\r\n");
        assertThat(MCterms.replace("\r\n","")).doesNotContain("\r","\n","\ufeff","\ufffd");
    }

    @Test void MCinstallerIconHasValidDirectoryAndAllRequiredResolutions()throws Exception {
        byte[] MCbytes=Files.readAllBytes(Path.of("installer","estudio-documental.ico"));
        assertThat(MCbytes).startsWith((byte)0,(byte)0,(byte)1,(byte)0);
        ByteBuffer MCicon=ByteBuffer.wrap(MCbytes).order(ByteOrder.LITTLE_ENDIAN);
        int MCcount=Short.toUnsignedInt(MCicon.getShort(4));
        assertThat(MCcount).isGreaterThanOrEqualTo(4);
        assertThat(MCbytes.length).isGreaterThanOrEqualTo(6+16*MCcount);
        Set<Integer> MCsizes=new HashSet<>();
        for(int MCi=0;MCi<MCcount;MCi++){
            int MCentry=6+16*MCi,MCwidth=Byte.toUnsignedInt(MCbytes[MCentry]),MCheight=Byte.toUnsignedInt(MCbytes[MCentry+1]);
            MCwidth=MCwidth==0?256:MCwidth;MCheight=MCheight==0?256:MCheight;
            assertThat(MCheight).isEqualTo(MCwidth);MCsizes.add(MCwidth);
            long MCsize=Integer.toUnsignedLong(MCicon.getInt(MCentry+8)),MCoffset=Integer.toUnsignedLong(MCicon.getInt(MCentry+12));
            assertThat(MCsize).isPositive();assertThat(MCoffset).isGreaterThanOrEqualTo(6L+16L*MCcount);
            assertThat(MCoffset+MCsize).isLessThanOrEqualTo(MCbytes.length);
        }
        assertThat(MCsizes).contains(16,32,48,256);
    }
}
