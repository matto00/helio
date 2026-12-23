import { useAppSelector } from "../../hooks/reduxHooks";

/** Every answer the backend sent for the signed-in user; undefined for no user or an older backend (every flag then reads off). */
export function useFeatureAnswers(): Record<string, boolean> | undefined {
  return useAppSelector((state) => state.auth.currentUser?.features);
}

/** HEL-2216: whether the backend turned the named feature on for the signed-in user. The app holds no rules, groups or defaults: no user,
 *  no `features` object, or a key the backend did not send is OFF. */
export function useFeature(name: string): boolean {
  return useAppSelector((state) => state.auth.currentUser?.features?.[name] === true);
}
