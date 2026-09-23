package org.itantra.app.handsfree

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsFreeCommandParserTest {
    @Test
    fun `look for rescue person activates survivor mode`() {
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("Look for rescue person"))
    }

    @Test
    fun `wake phrase can be included in command`() {
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("Hey iTantra, I need rescue"))
    }

    @Test
    fun `rescue station command does not activate survivor mode`() {
        assertEquals(HandsFreeCommand.StartRescueStation, HandsFreeCommandParser.parse("Start rescue station"))
    }

    @Test
    fun `local language rescue commands remain deterministic`() {
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("मुझे बचाओ"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("எனக்கு உதவி வேண்டும்"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("నాకు సహాయం కావాలి"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("ನನಗೆ ಸಹಾಯ ಬೇಕು"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("എനിക്ക് സഹായം വേണം"))
    }

    @Test
    fun `send keeps the message body`() {
        assertEquals(HandsFreeCommand.SendMessage("we need water"), HandsFreeCommandParser.parse("Send message we need water"))
    }

    @Test
    fun `unknown speech is never guessed as an emergency action`() {
        assertTrue(HandsFreeCommandParser.parse("What time is it") is HandsFreeCommand.Unknown)
    }

    @Test
    fun `user voice commands are parsed accurately`() {
        // 1. hey iTantra open chats
        assertEquals(HandsFreeCommand.OpenChats, HandsFreeCommandParser.parse("hey iTantra open chats"))
        assertEquals(HandsFreeCommand.OpenChats, HandsFreeCommandParser.parse("open chats"))
        assertEquals(HandsFreeCommand.OpenChats, HandsFreeCommandParser.parse("chats"))

        // 2. hey iTantraopen link & hey iTantra open link
        assertEquals(HandsFreeCommand.OpenLink, HandsFreeCommandParser.parse("hey iTantraopen link"))
        assertEquals(HandsFreeCommand.OpenLink, HandsFreeCommandParser.parse("hey iTantra open link"))
        assertEquals(HandsFreeCommand.OpenLink, HandsFreeCommandParser.parse("open link"))
        assertEquals(HandsFreeCommand.OpenLink, HandsFreeCommandParser.parse("link"))

        // 3. hey iTantra open health
        assertEquals(HandsFreeCommand.OpenHealth, HandsFreeCommandParser.parse("hey iTantra open health"))
        assertEquals(HandsFreeCommand.OpenHealth, HandsFreeCommandParser.parse("open health"))
        assertEquals(HandsFreeCommand.OpenHealth, HandsFreeCommandParser.parse("health"))

        // 4. hey iTantra on rescue station
        assertEquals(HandsFreeCommand.StartRescueStation, HandsFreeCommandParser.parse("hey iTantra on rescue station"))
        assertEquals(HandsFreeCommand.StartRescueStation, HandsFreeCommandParser.parse("on rescue station"))
        assertEquals(HandsFreeCommand.StartRescueStation, HandsFreeCommandParser.parse("rescue station"))
        assertEquals(HandsFreeCommand.StartRescueStation, HandsFreeCommandParser.parse("turn on rescue station"))

        // 5. hey iTantra i am in danger -> I NEED RESCUE
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("hey iTantra i am in danger"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("i am in danger"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("danger"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("in danger"))
        assertEquals(HandsFreeCommand.NeedRescue, HandsFreeCommandParser.parse("sos"))
    }
}
