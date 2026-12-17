# HEL-1875: AI disclosure in assistant surfaces (Anthropic Usage Policy)

## Description

Third-party compliance, from the Nov 24 pre-release review.

### Where the requirement comes from

* Anthropic's Usage Policy: where users interact directly with Claude in an automated service such as a chatbot, the
  business must disclose that they're talking to an AI system. This came from a secondary copy of the policy; confirm
  against anthropic.com's current text.

## Acceptance criteria

- [ ] The assistant and "Refine with AI" surfaces say plainly that responses are AI-generated, at least at the start of
  each conversation.
- [ ] The terms of service cover AI-generated output.

## Driver brief (binding, condensed; full text in the main checkout's .concertino/scratch/driver/prompts/p1875.txt)

- Quote the policy's exact sentence and the date read in design.md.
- List every surface where a user talks to the model or reads its output, and say what each discloses today and after.
- Conversational surfaces: a plain sentence at the start of each conversation, visible without hover, read by a screen
  reader. Labels elsewhere short. No modal, no consent step, nothing that repeats on every message.
- One shared component and one wording. Follow DESIGN.md; compare against the running app in both themes at 390 and
  1280 px. Do not noticeably shrink the composer or the message area at 390 px.
- terms.html section 5 already covers AI output: if it meets criterion 2, record the proof and leave legal text alone.
- Copy: plain words, no marketing. Say "AI-generated".
- No migration expected.
