import { describe, expect, it } from 'vitest'
import { getPermissions } from './permissions'

describe('getPermissions', () => {
  it('lets the owner change the trip in either mode', () => {
    for (const mode of ['OPEN', 'REVIEW'] as const) {
      const perms = getPermissions('OWNER', mode, 'UPCOMING')
      expect(perms).toMatchObject({ canEdit: true, editReason: null, isOwner: true, ownerReason: null })
    }
  })

  it('lets an editor change the trip only in Open mode', () => {
    expect(getPermissions('EDITOR', 'OPEN', 'UPCOMING')).toMatchObject({ canEdit: true, editReason: null })
    expect(getPermissions('EDITOR', 'REVIEW', 'UPCOMING')).toMatchObject({
      canEdit: false,
      editReason: 'The owner reviews changes',
      canSuggest: true,
    })
  })

  it('keeps a viewer out of everything, with a reason', () => {
    const perms = getPermissions('VIEWER', 'OPEN', 'UPCOMING')
    expect(perms).toMatchObject({
      canEdit: false,
      editReason: "Viewers can't edit",
      canSuggest: false,
      suggestReason: "Viewers can't edit",
      canUseAI: false,
      isOwner: false,
      ownerReason: 'Only the owner can do this',
    })
    expect(perms.aiReason).toBeTruthy()
  })

  it('takes no new suggestions on a completed or cancelled trip', () => {
    expect(getPermissions('EDITOR', 'REVIEW', 'COMPLETED')).toMatchObject({
      canSuggest: false,
      suggestReason: 'A completed trip takes no new suggestions',
    })
    expect(getPermissions('OWNER', 'OPEN', 'CANCELLED').canSuggest).toBe(false)
    // The owner can still edit it directly, as the server allows
    expect(getPermissions('OWNER', 'OPEN', 'CANCELLED').canEdit).toBe(true)
  })

  it('lets owners and editors use the AI assistant in both modes', () => {
    expect(getPermissions('EDITOR', 'REVIEW', 'UPCOMING').canUseAI).toBe(true)
    expect(getPermissions('OWNER', 'REVIEW', 'UPCOMING').canUseAI).toBe(true)
  })
})
