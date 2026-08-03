import { RouterProvider } from 'react-router-dom'
import { router } from './router'
import { ConsoleLocaleProvider } from '../i18n/ConsoleLocaleProvider'
import { RuntimeModeProvider } from '../runtime/RuntimeModeProvider'
export function App() { return <ConsoleLocaleProvider><RuntimeModeProvider><RouterProvider router={router}/></RuntimeModeProvider></ConsoleLocaleProvider> }
