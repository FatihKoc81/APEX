package com.apex.app
import org.junit.Assert.*
import org.junit.Test

class OwnerExtensions651Test {
    private val github=ownerExtensionCatalog.first{it.id=="github"}
    @Test fun primaryActionDoesNotInventAConnection(){
        assertEquals("Yenile",ownerExtensionPrimaryLabel(github,true))
        assertEquals("Ekle",ownerExtensionPrimaryLabel(github,false))
        assertEquals("Bağla",ownerExtensionPrimaryLabel(github.copy(available=true),false))
        assertEquals("Kurulum",ownerExtensionPrimaryLabel(github.copy(installed=true),false))
        assertEquals("Yönet",ownerExtensionPrimaryLabel(github.copy(installed=true,enabled=true,available=true,connected=true,status="connected"),false))
        assertEquals("Yönet",ownerExtensionPrimaryLabel(github.copy(installed=true,enabled=true,available=true,status="partial"),false))
        assertEquals("Yenile",ownerExtensionPrimaryLabel(github.copy(status="connection_check_failed"),false))
        assertEquals("Tamamla",ownerExtensionPrimaryLabel(github.copy(installed=true,enabled=true,available=true,status="authorization_pending"),false))
        assertEquals("Kurulum",ownerExtensionPrimaryLabel(github.copy(implemented=false),false))
    }
    @Test fun plannedServicesAreSeparateFromActualRegistry(){
        assertTrue(ownerPlannedExtensions.size>=14)
        assertEquals(ownerPlannedExtensions.size,ownerPlannedExtensions.map{it.id}.distinct().size)
        val known=ownerExtensionCatalog.filter{it.implemented}.map{it.id}.toSet()
        assertTrue(ownerPlannedExtensions.none{it.id in known})
        assertEquals(9,ownerExtensionCatalog.size) // existing strict server registry is unmodified
        assertTrue(ownerPlannedExtensions.none{it.id.contains("openrouter",ignoreCase=true)})
    }
}
