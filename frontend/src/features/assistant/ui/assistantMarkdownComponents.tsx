import type { ComponentPropsWithoutRef } from "react";

// HEL-2040 D4/D6 -- react-markdown component overrides for assistant replies. Kept in their own module so jest renders
// them directly (react-markdown is mocked there).

type WithNode<T> = T & { node?: unknown };

/** An empty href (an unsafe scheme the URL rule blanked) renders as plain text; an absolute http(s) URL opens in a new
 *  tab; anything else (root-relative, mailto) keeps the transformed href in this tab. */
export function AssistantLink({
  href,
  children,
  node: _node,
}: WithNode<ComponentPropsWithoutRef<"a">>) {
  if (!href) return <span>{children}</span>;
  const external = /^https?:\/\//i.test(href);
  return (
    <a href={href} rel="noopener noreferrer" {...(external ? { target: "_blank" } : {})}>
      {children}
    </a>
  );
}

/** A reply is model output that web content can steer, and an image URL is fetched without a click: show the alt text. */
export function AssistantImage({ alt }: WithNode<ComponentPropsWithoutRef<"img">>) {
  return <span>{alt}</span>;
}

/** A table wider than the bubble scrolls inside this wrapper instead of widening the chat column. */
export function AssistantTable({
  children,
  node: _node,
}: WithNode<ComponentPropsWithoutRef<"table">>) {
  return (
    <div className="message-turn__table-scroll">
      <table>{children}</table>
    </div>
  );
}

export const assistantMarkdownComponents = {
  a: AssistantLink,
  img: AssistantImage,
  table: AssistantTable,
};
