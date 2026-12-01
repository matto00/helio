// saveRefusalText -- HEL-1894: the sentence a refused draft save shows. Names the subject (step or Output) once and ends the
// server's message in exactly one sentence terminator before "Your draft is still here."

type RefusalSubject = { kind: "step" | "output"; name: string };

const TERMINATED = /[.!?…]["'”’)\]]*$/;

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

export function saveRefusalText(notice: {
  message: string;
  subject: RefusalSubject | null;
}): string {
  const { subject } = notice;
  let message = notice.message.trim();
  let prefix = "Couldn't save: ";
  if (subject !== null) {
    const word = subject.kind === "output" ? "Output" : "Step";
    const rest = message.replace(new RegExp(`^${word} "${escapeRegExp(subject.name)}":\\s+`), "");
    // Colon form: the prefix names the subject, so the message's own leading subject is dropped. Any other shape names
    // the subject inside the message already, so it keeps the bare prefix. (The message is trimmed, so a remainder is
    // never empty.)
    if (rest !== message) {
      prefix = `Couldn't save ${subject.kind === "output" ? "Output" : "step"} "${subject.name}": `;
      message = rest;
    }
  }
  const ended = TERMINATED.test(message) ? message : `${message}.`;
  return `${prefix}${ended} Your draft is still here.`;
}
