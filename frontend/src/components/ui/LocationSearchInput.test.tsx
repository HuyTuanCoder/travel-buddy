import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import LocationSearchInput from './LocationSearchInput'

const places = vi.hoisted(() => ({ library: null as unknown }))
vi.mock('@vis.gl/react-google-maps', () => ({ useMapsLibrary: () => places.library }))

describe('place search box', () => {
  it('reports the picked place and ignores incomplete picks', () => {
    let onChange = () => {}
    let place: object = {}
    const removeListener = vi.fn()
    places.library = {
      Autocomplete: class {
        addListener(_event: string, callback: () => void) {
          onChange = callback
          return 'listener'
        }
        getPlace() {
          return place
        }
      },
    }
    vi.stubGlobal('google', { maps: { event: { removeListener } } })

    const onPlaceSelected = vi.fn()
    const { unmount } = render(<LocationSearchInput onPlaceSelected={onPlaceSelected} />)

    onChange()
    expect(onPlaceSelected).not.toHaveBeenCalled()
    place = { place_id: 'p1', name: 'Tower' }
    onChange()
    expect(onPlaceSelected).toHaveBeenCalledWith('p1', 'Tower')

    expect(screen.getByPlaceholderText('Search for a place...')).toBeTruthy()
    unmount()
    expect(removeListener).toHaveBeenCalledWith('listener')
  })
})
