/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.embabel.agent.shell.prompt

import com.embabel.agent.spi.logging.personality.colossus.ColossusColorPalette
import com.embabel.agent.spi.logging.personality.hitchhiker.HitchhikerColorPalette
import com.embabel.agent.spi.logging.personality.montypython.MontyPythonColorPalette
import com.embabel.agent.spi.logging.personality.severance.LumonColorPalette
import com.embabel.agent.spi.logging.personality.starwars.StarWarsColorPalette
import com.embabel.common.util.RandomFromFileMessageGenerator
import org.jline.utils.AttributedString
import org.jline.utils.AttributedStyle
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.shell.jline.PromptProvider
import org.springframework.stereotype.Component

/**
 * Vanilla prompt provider
 */
internal class DefaultPromptProvider : PromptProvider {
    override fun getPrompt() = AttributedString(
        "embabel> ",
        AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW)
    )
}

@Component
@ConditionalOnProperty(name = ["embabel.agent.logging.personality"], havingValue = "colossus")
class ColossusPromptProvider : MessageGeneratorPromptProvider(
    color = ColossusColorPalette.PANEL,
    prompt = "Colossus",
    messageGenerator = RandomFromFileMessageGenerator(
        url = "logging/colossus.txt"
    ),
)

val GuideEntries = listOf(
    "DON'T PANIC",
    "Mostly Harmless",
    "The Restaurant at the End of the Universe",
    "Life, the Universe and Everything",
    "So Long, and Thanks for All the Fish",
    "Milliways",
    "Infinite Improbability Drive",
    "Vogon Constructor Fleet",
    "Magrathea",
    "Heart of Gold",
    "Babel Fish",
    "Pan Galactic Gargle Blaster",
    "Trillian",
    "Zaphod Beeblebrox",
    "Arthur Dent",
    "Ford Prefect",
    "Marvin the Paranoid Android",
    "Deep Thought",
    "42",
)

@Component
@ConditionalOnProperty(name = ["embabel.agent.logging.personality"], havingValue = "hitchhiker")
class HitchhikerPromptProvider : MessageGeneratorPromptProvider(
    color = HitchhikerColorPalette.BABEL_GREEN,
    prompt = GuideEntries.random(),
    messageGenerator = RandomFromFileMessageGenerator(
        url = "logging/hitchhiker.txt"
    ),
)

@Component
@ConditionalOnProperty(name = ["embabel.agent.logging.personality"], havingValue = "montypython")
class MontyPythonPromptProvider : MessageGeneratorPromptProvider(
    color = MontyPythonColorPalette.BRIGHT_RED,
    prompt = "pythons",
    messageGenerator = RandomFromFileMessageGenerator(
        url = "logging/montypython.txt"
    ),
)

val LumonDepartments = listOf(
    "MDR",
    "Lumon",
    "Choreography and Merriment",
    "Mammalians Nurturable",
    "Optics And Design",
    "Perpetuity Wing",
    "Macrodata Refinement",
    "The Board",
    "Wellness",
    "Testing Floor",
)

@Component
@ConditionalOnProperty(name = ["embabel.agent.logging.personality"], havingValue = "severance")
class SeverancePromptProvider : MessageGeneratorPromptProvider(
    color = LumonColorPalette.MEMBRANE,
    prompt = LumonDepartments.random(),
    messageGenerator = RandomFromFileMessageGenerator(
        url = "logging/severance.txt"
    ),
)

@Component
@ConditionalOnProperty(name = ["embabel.agent.logging.personality"], havingValue = "starwars")
class StarWarsPromptProvider : MessageGeneratorPromptProvider(
    color = StarWarsColorPalette.YELLOW_ACCENT,
    prompt = "starwars",
    messageGenerator = RandomFromFileMessageGenerator(
        url = "logging/starwars.txt"
    ),
)
