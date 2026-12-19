package dev.foxtok.runtime;

import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public class InterfaceLanguageTest {
    @Test public void choicesAddressFullTranslationTablesWithoutModifyingJavaDefaults() {
        Locale original = Locale.getDefault();
        for (String tag : new String[]{"ru-RU","uk-UA","en","es","de-DE","fr","tr-TR"}) {
            Locale result = InterfaceLanguage.resolve(tag.substring(0,2));
            assertEquals(tag, result.toLanguageTag());
        }
        for (String value : new String[]{null,"auto","ru-RU","us","invalid",""})
            assertNull(InterfaceLanguage.resolve(value));
        assertEquals(original, Locale.getDefault());
    }

    @Test public void explicitLanguageLookupsBelongToTikTok() {
        assertTrue(InterfaceLanguage.implicit(new Object[]{null}));
        assertTrue(InterfaceLanguage.implicit(new Object[]{null,null,null}));
        assertFalse(InterfaceLanguage.implicit(new Object[]{null,null,"ru"}));
        assertFalse(InterfaceLanguage.implicit(new Object[]{null,"en",null}));
        assertFalse(InterfaceLanguage.implicit(new Object[]{null,"",""}));
        assertFalse(InterfaceLanguage.implicit(new Object[]{}));
    }
}
