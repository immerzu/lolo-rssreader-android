package de.lolo.rssreader.data.repository

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * RSS-DIAG-001: Ein abgeschlossener Lesefluss muss eindeutig klassifiziert werden.
 *
 * Der Fehlerfall ist im Code besonders heikel: `catch` schluckt den finalen Lesefehler,
 * damit der Collector keine Exception sieht. Ein reiner Blick auf `onCompletion(error)`
 * wuerde diesen Abbruch deshalb als regulaeren Abschluss melden.
 */
class DataReadCompletionTest {

    @Test
    fun abbruchDurchCoroutineWirdAlsAbbruchErkannt() {
        assertEquals(
            DataReadCompletion.CANCELLED,
            classifyDataReadCompletion(
                completionError = CancellationException("Screen verlassen"),
                lastFailure = null
            )
        )
    }

    @Test
    fun endeNachFehlversuchenWirdNichtAlsAbschlussGewertet() {
        // Der finale Fehler wurde im catch geschluckt: completionError == null,
        // aber der letzte Fehler ist bekannt.
        assertEquals(
            "Ein nach Fehlversuchen beendeter Fluss ist kein regulaerer Abschluss",
            DataReadCompletion.FAILED_AFTER_RETRIES,
            classifyDataReadCompletion(
                completionError = null,
                lastFailure = IllegalStateException("Datenbank gesperrt")
            )
        )
    }

    @Test
    fun durchgereichterFehlerWirdAlsFehlschlagErkannt() {
        assertEquals(
            DataReadCompletion.FAILED_AFTER_RETRIES,
            classifyDataReadCompletion(
                completionError = IllegalStateException("Datenbank gesperrt"),
                lastFailure = null
            )
        )
    }

    @Test
    fun abschlussOhneFehlerBleibtAbschluss() {
        assertEquals(
            DataReadCompletion.COMPLETED,
            classifyDataReadCompletion(completionError = null, lastFailure = null)
        )
    }
}
