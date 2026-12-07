package com.jarvis.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

// Testes do "só a minha voz", com vozes simuladas (vetores de 128 números)
class MinhaVozTest {

    private val r = Random(42)

    private fun aleatorio() = DoubleArray(128) { r.nextGaussian() }

    // Mesma pessoa: a voz base com uma variação a cada vez (ruído, distância do celular)
    private fun variar(base: DoubleArray, ruido: Double) = DoubleArray(base.size) { base[it] + r.nextGaussian() * ruido }

    @Test
    fun aceitaODonoERecusaOutros() {
        val ricardo = aleatorio()
        val perfil = MinhaVoz.criarPerfil(List(8) { variar(ricardo, 0.6) })
        assertNotNull(perfil)
        val p = perfil!!
        assertTrue(p.limite in MinhaVoz.LIMITE_MIN..MinhaVoz.LIMITE_MAX)
        // O dono, em 50 tentativas novas, inclusive com um pouco mais de ruído (ventilador)
        val aceitas = (1..50).count { MinhaVoz.conferir(p, variar(ricardo, 0.8), 50).aceita }
        assertTrue("dono aceito $aceitas de 50", aceitas >= 48)
        // Outras 50 pessoas
        val estranhos = (1..50).count { MinhaVoz.conferir(p, aleatorio(), 50).aceita }
        assertEquals(0, estranhos)
    }

    @Test
    fun semPerfilAceitaTodos() {
        val c = MinhaVoz.conferir(null, aleatorio(), 50)
        assertTrue(c.aceita)
        assertNull(c.nota)
        assertEquals("", MinhaVoz.textoRegistro(c, null))
    }

    @Test
    fun semVetorOuFalaCurtaRecusa() {
        val p = MinhaVoz.criarPerfil(List(8) { variar(aleatorio(), 0.1) })!!
        assertFalse(MinhaVoz.conferir(p, null, 50).aceita)
        assertFalse(MinhaVoz.conferir(p, p.media, 10).aceita)
        assertFalse(MinhaVoz.conferir(p, DoubleArray(5) { 1.0 }, 50).aceita)
        assertTrue(MinhaVoz.conferir(p, p.media, 50).aceita)
    }

    @Test
    fun poucasAmostrasNaoFormamPerfil() {
        assertNull(MinhaVoz.criarPerfil(List(4) { aleatorio() }))
        assertNull(MinhaVoz.criarPerfil(listOf(DoubleArray(128), DoubleArray(64), DoubleArray(128), DoubleArray(128), DoubleArray(128))))
    }

    @Test
    fun salvarELer() {
        val p = MinhaVoz.criarPerfil(List(8) { variar(aleatorio(), 0.5) })!!
        val lido = MinhaVoz.ler(MinhaVoz.salvar(p))!!
        assertEquals(p.limite, lido.limite, 1e-12)
        assertEquals(p.media.size, lido.media.size)
        for (i in p.media.indices) assertEquals(p.media[i], lido.media[i], 1e-12)
        assertNull(MinhaVoz.ler(null))
        assertNull(MinhaVoz.ler("lixo"))
        assertNull(MinhaVoz.ler("0.4;1,2,x"))
    }

    @Test
    fun textoDoRegistro() {
        val p = MinhaVoz.Perfil(DoubleArray(128) { 1.0 }, 0.45)
        val c = MinhaVoz.conferir(p, DoubleArray(128) { 1.0 }, 50)
        assertEquals(" | voz 1,00 (limite 0,45)", MinhaVoz.textoRegistro(c, p))
        assertEquals(" | voz não conferida", MinhaVoz.textoRegistro(MinhaVoz.conferir(p, null, 50), p))
    }
}
