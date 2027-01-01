package com.apex.app
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class Play664UpgradeFixture {
    private val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    private val session=PlaySession("apxplay1."+"U".repeat(43),System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"Upgrade Fixture")
    private val kept="00000000-0000-4000-8000-000000000661"
    private val second="00000000-0000-4000-8000-000000000662"
    @Test fun seed660() {
        assertEquals("com.fatihkoc.apexassistant",ctx.packageName)
        assertEquals(660,BuildConfig.VERSION_CODE)
        PlaySessionStore.clear(ctx)
        assertTrue(PlaySessionStore.save(ctx,session))
        assertTrue(PlayMemberCache.save(ctx,session,PlayMemberSnapshot(listOf(MemberChat(kept,listOf(MemberTurn("user","legacy user"),MemberTurn("assistant","legacy answer")),"Persisted name",true),MemberChat(second,listOf(MemberTurn("user","other chat")))),kept,mapOf(second to "retained draft"),System.nanoTime())))
        assertEquals("retained draft",PlayMemberCache.load(ctx,session)?.drafts?.get(second))
        ctx.getSharedPreferences("play664_upgrade_fixture",0).edit().putString("previous","same-app-data").commit()
    }
    @Test fun verify664() {
        assertEquals("com.fatihkoc.apexassistant",ctx.packageName)
        assertEquals(704,BuildConfig.VERSION_CODE)
        assertEquals("same-app-data",ctx.getSharedPreferences("play664_upgrade_fixture",0).getString("previous",null))
        val original=checkNotNull(PlaySessionStore.load(ctx))
        assertEquals(session.token,original.token)
        val stored=checkNotNull(PlayMemberCache.load(ctx,original))
        assertEquals(kept,stored.selected)
        assertEquals("legacy answer",stored.chats.first{it.id==kept}.turns.last().text)
        assertTrue(stored.chats.first{it.id==kept}.pinned)
        assertEquals("Persisted name",stored.chats.first{it.id==kept}.customTitle)
        assertEquals("retained draft",stored.drafts[second])
        assertEquals("other chat",stored.chats.first{it.id==second}.turns.first().text)
        assertEquals("",OwnerTestBuild.ORIGIN)
        assertNull(OwnerTestApi.create(ctx.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,ctx))
        PlaySessionStore.clear(ctx)
    }
}
